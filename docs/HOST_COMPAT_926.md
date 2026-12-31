# B 站 9.26.0 兼容性排查（尝试修复记录）

对象：`E:\下载base(1).apk`（LSPatch 修补包，`assets/lspatch/origin.apk` 清单版本
`versionCode=9260100 / versionName=9.26.0`）与 `FuckBiliAds-20261228-175156.log.txt`。
旧版兼容基线：9.23.0 / 9.25.0（`work/reverse/v926` 与 `work/reverse/dex926` 为实际反编译 dex）。

本版 `1.4.7-pre` 中与 9.26.0 相关的改动属于**尝试修复**：已用 9.26.0 dex 做结构核对并在可用的
9.25.0 真机上做了安装冒烟，9.26.0 真机运行结果等待测试反馈。

> 最新 `1.5.2` 对 9.25 / 9.26 的适配范围与验证状态见第 6 节。

## 1. 已确认失效并尝试修复的功能

### 1.1 暂停页广告倒计时与广告拦截

**现象/证据**：日志中旧 Hook 仍显示安装成功：

- `MainHook.PausedPageAd -> AdPausedPagePanel#onCreateView(ViewGroup)`
- `MainHook.PausedCountDown -> VDPausedPage#getCountDownView(...)`
- `MainHook.DetailAdShowPanel -> DetailAdService#showPanel(...)`

但运行期间没有 `paused countdown view suppressed`、`paused page ad dismissed` 等日志，暂停页
照常显示广告与倒计时。

**原因**：9.26.0 播放页改走 `theseus2` 的新暂停流程：
`com.bilibili.ship.theseus2.united.page.pausedpage.PausedPageController` 通过
`kntr.app.ad.biz.videodetail.pausedpage.PausedPageAdFlow` 请求暂停广告，结果类型为
`PausedPageAdResult`（`Ready / StockOnly / NoAd / Error / Unsupported`）。倒计时由
`AdPausedPageScreenKt` 的 Compose 层渲染，不再经过旧的 `VDPausedPage#getCountDownView` 或
`AdPausedPagePanel#onCreateView`。

**尝试修复**（`PausedPageAdSniper`）：

- 目标类先按可读类名 `kntr.app.ad.biz.videodetail.pausedpage.PausedPageAdFlowImpl` 加载，若不存在/
  不匹配则等 DexKit 特征兜底；
- DexKit 用唯一上报事件字符串 `paused_page_countdown_show` 找候选类；
- 在候选类上按签名找 `request(PausedPageAdRequest, Continuation): Object` 与
  `fromViewEndPage(byte[], PausedPagePlayerOrientation)`；
- 从 `fromViewEndPage` 返回类型（`PausedPageAdResult`）的嵌套类 `NoAd` 取 `INSTANCE`；
- 两个方法在广告拦截开关开启时直接返回 `NoAd`，Controller 会按“无广告”分支收尾，不进入倒计时、
  不挂 Compose 广告层；
- 旧 `AdPausedPagePanel` / `VDPausedPage#getCountDownView` / `DetailAdService#showPanel` Hook 保留，
  供 9.18~9.25 旧播放页使用。

### 1.2 视频下方 UnderPlayer 广告（截图中的“蔚来 ES8”卡片）

**现象/证据**：9.26.0 播放页暂停后，播放器下方出现带“广告”标记的卡片；旧的
`ViewBindings.findChildViewById(underplayer_container)` 与
`VideoRelateAdViewFactory#createViewHolder` Hook 均正常安装，但没有拦住该卡片。

**原因**：9.26.0 详情页新增 Compose 版 UnderPlayer 广告：
`com.bilibili.ship.theseus2.ugc.ad.AndroidUnderPlayerAdService`（混淆类 `c`）通过
`h(viewState, Function1)` 判断是否挂载，`g(viewState, Function1, Function1,
AdUnderPlayerScrollBehavior, Function0, boolean)` 真正挂载广告；数据/面板位于
`kntr.app.ad.biz.videodetail.underplayer`、`kntr.app.ad.biz.panel`。旧 View 体系 Hook 不会命中。

**尝试修复**（`UnderPlayerAdSniper`）：

- DexKit 用挂载方法读取的唯一设备决策键 `cm.under_video_anim_delay_time` 找候选类，不写死混淆类名；
- 在候选类上按结构匹配：
  - 返回 `boolean`、参数为 `(任意, kotlin.jvm.functions.Function1)` 的挂载判定方法；
  - 返回 `void`、参数为 `(任意, Function1, Function1, *AdUnderPlayerScrollBehavior, Function0, boolean)`
    的挂载方法；
- 广告拦截开启时，判定方法返回 `false`，挂载方法直接空操作；关闭广告拦截时原样放行；
- 旧 `UnderPlayerContainer` / `BiliAdSniper`（`VideoRelateAdViewFactory`）Hook 保留兼容旧版。

### 1.3 小视频自定义剔除（“影视”仍出现）与新版小视频广告

**现象/证据**：日志持续输出
`story list not found (activity=kntr.common.compose.launcher.StoryVideoCmpActivity)`；
旧 `StoryAdFilter` 绑定的 `StoryPagerPlayer` 仍能安装 Hook，但 9.26.0 实际使用的是
`kntr.common.compose.launcher.StoryVideoCmpActivity`（Compose/Vertex 新播放器），不再走
`StoryPagerPlayer` 的方法，因此入口过滤和自定义内容类型剔除都没有作用。

**原因/新链路**：

- 新小视频条目模型为 `o5q2`（`toString` 可见 `StoryItem(id=..., kind=..., cardGoto=...,
  gotoType=..., adInfoJson=..., adType=..., naturalAd=...)`）；
- 语义类型字段在字节码里被重命名为单字母 `f`，值为 `vertical_pgc` / `vertical_live` /
  `vertical_course` / `vertical_preview_av` / `vertical_preview_av_v2`（由 `jaq2.F` 构造）；
- 所有刷新/追加/预加载的 `List<o5q2>` 都汇入
  `com.bilibili.story.feed.FeedScope.s(List, Integer, boolean, PreloadReason, ..., Continuation)`，
  再调用静态默认参数桥 `A(...)` 更新 `MutableStateFlow<b5h0>`（`b5h0.b` 为当前列表）。

**尝试修复**（`StoryContentFilter` 扩展 + `StoryComposeFilter`）：

- `StoryContentFilter.gotoOf` 先读旧模型 `goto` 字段；若没有，再扫描条目类的 String 字段值是否
  属于已知 `vertical_*` 语义类型集合，不依赖混淆字段名；`vertical_preview_av_v2` 也映射到
  “充电/预览视频”；
- `StoryComposeFilter`：早期按可读类名 `com.bilibili.story.feed.FeedScope`，DexKit 兜底用唯一
  校验字符串 `Items must belong to feed ` 找类；按形状定位实例 suspend 方法
  `(List, Integer, boolean, *PreloadReason, ..., Continuation): Object`；
- 在该方法进入状态更新前过滤 `List` 参数：
  - 旧 `StoryAdFilter.isAd` 判定广告；新条目扫描 String 字段中的
    `adInfoJson` 并检查 `feedIsAd`/`is_ad`/`isAd` 标记；
  - `StoryContentFilter.match(item, mask)` 命中用户启用的类型（如“影视/番剧” `vertical_pgc`）；
  - 同步修正当前页码（减掉当前页之前被剔除的数量并夹紧范围），保留列表新实例，不改宿主原列表；
- 旧 `StoryPagerPlayer` 的 `StoryAdFilter` / `StoryAdSniper` Hook 全部保留，仅旧播放器使用。

## 2. 其余 Hook 对 9.26.0 的核对

| 功能 | 9.26.0 日志/静态核对 | 结论 |
|---|---|---|
| 首页右上角游戏中心（旧框架 + KHome） | `[HOME] 提前挂载: 旧框架=true KHome=true`，运行日志 `已隐藏右上角游戏中心入口（旧框架）` | 兼容，保留 |
| 首页广告卡片（`BiliGsonLobotomy`） | 目标类解析为 `mb4`，`拦截广告卡片标识，原始值: cm_v2`；`mb4` 仍含 `rcmd_reason_style/badge_style/uri` 等字段 | 兼容 |
| 首页 Banner/多视频卡（`BiliCardAdSniper`） | `BiliCardAdSniper.BannerSetCards -> abf#l(List)` 安装成功 | 兼容 |
| 首页标签屏蔽（1.4.7 新增，`HomeTagFilter`） | 9.26 `PegasusViewModel.getState()` 返回 `ma22`，其 `a` 为 `c5h0`（`List + boolean + 2×Function1`，含 4 参构造器）；`I1` 仍为 11 参静态桥（内部参数类型 `xuz0` 变更但返回结构不变）；`mb4` 标签字段与 `uri.player_preload.qn_feature` 仍在 | 结构查找兼容，待 9.26 真机验证 |
| 首页标签屏蔽（规则 UI/配置/补拉） | 读取宿主私有配置、`I1` 调用方式不变 | 兼容，待真机验证 |
| 开屏请求拦截 | `OkHttpClient$Builder#build` 安装；日志 `拦截开屏请求 /x/v2/splash/list|show|brand/list` | 兼容 |
| 开屏缓存展示兜底 | `BaseSplash#qb(boolean)` 安装成功（`缓存展示兜底已安装`） | 兼容 |
| 开屏缓存广告页创建拦截 | `SplashManager` 旧静态工厂方法已不存在（日志 `NoSuchMethodException: SplashManager commercial page factory`） | **旧入口失效，尝试失败的残留项**；展示兜底仍在，本次未改签名 |
| 对象层 Pegasus 原始响应过滤（`GlobalAdSniperEngine`） | `PegasusGsonParser parse(ResponseBody)` 在 9.23/9.25 已失败（解析器为 `TypeAdapter`，无此方法） | 历史既有问题，非 9.26 回归；首页广告实际由 `BiliGsonLobotomy`+Banner Hook 处理 |
| 播放页旧广告 Hook（`MainHook.PausedPageAd/PausedCountDown/DetailAdShowPanel/UnderPlayerContainer`） | 均安装成功但 9.26 新链路不调用 | 保留作为旧版兼容；新链路由 1.1/1.2 两个 Sniper 覆盖 |
| 旧关联广告工厂（`BiliAdSniper`） | `VideoRelateAdViewFactory#createViewHolder` 安装成功 | 旧版兼容保留；新版 UnderPlayer 另走新 Hook |
| 小视频旧 Hook（`StoryAdFilter`/`StoryAdSniper`/`StoryShareMark`/`StoryGesture`/`StoryAvatarJump`） | 旧类仍存在且安装成功；新播放器为 `StoryVideoCmpActivity` | 旧版兼容保留；新播放器由 `StoryComposeFilter` 覆盖 |
| 底栏隐藏会员购/发布（`BiliBottomNavSniper`） | `ndt2#a(Garb,int)` 与 `BaseMainFrameFragment` 三个 Hook 安装成功 | 兼容（沿用旧主页框架） |
| 关注页广告/设置（`FollowingListAdSniper`/`FollowingTopLeftButton`） | `DynAllReply` 与 `ExhibitionFragment#onCreateView` Hook 全部安装成功 | 未发现 9.26 失效证据，保留 |
| 直播间 WebView 广告（`LiveRoomAdSniper`） | `NativeWebView$d#shouldInterceptRequest` 安装成功 | 兼容待验证 |
| 视频提及组件（`BiliMentionedSniper`） | `sz33#bindToView/createViewEntry` 安装成功 | 兼容待验证 |
| 免流提示（`FreeDataToastSniper`） | `NetworkShowToastService#f(ContinuationImpl)` 安装成功 | 兼容待验证 |
| 设置入口（`MineServiceEntry`） | 日志 `mine entry injected`、`mine entry clicked`、`settings opened`；9.26 分组变为 `group 5, item 4` | 兼容 |
| 弹幕发送者/分享标记/简介复制/宿主更新/底栏装扮重排 | 对应 Hook 在 9.26 日志中均安装成功 | 未发现失效证据，保留 |
| HD 缓存开屏页（`HdCachedPageGate`） | 手机版日志报 HD 类不存在 | 正常（仅 HD 包启用） |

## 3. 验证

- 单测：22 个测试套件、103 项全部通过（新增 `PausedPageAdSniperTest` 3 项、
  `StoryComposeFilterTest` 3 项、`UnderPlayerAdSniperTest` 2 项、`StoryContentFilterTest` 增 2 项）。
- 9.25.0 真机：安装后启动日志确认新版 Hook 安装成功、无崩溃；旧版兼容 Hook 仍在。
- 9.26.0 真机：尚未验证；本预发布版本为“尝试修复”，欢迎在 9.26.0 设备上反馈结果。

## 4. 1.4.8 二次修复（依据 2026-12-28 19:04 日志）

`FuckBiliAds-20261228-190420.log.txt`（1.4.7-pre on 9.26.0）显示：

- `[UNDERPLAYER]` 新版视频下方广告拦截有 4 次运行期命中，说明该链路已拦住。
- `[PAUSE]` 仅有安装日志、运行期 0 命中；`story(compose)` 仅剔除 1 条“直播 *1”，没有
  “影视/番剧”或广告剔除记录，带小火箭图标的推广视频既未剔除也未跳过。
- 首页信息流仍出现 `cm_double_v9` / `ad_inline_av` 广告卡片未替换。

### 4.1 小视频过滤只覆盖了初始替换批次

9.26 新 Compose 播放器的 `com.bilibili.story.feed.FeedScope` 有多个列表写入口，**只有
`s(List, ...)`（replaceItems）走实例方法**，其余入口都直接调用静态默认参数桥
`FeedScope.A(FeedScope, List, int, PreloadReason, ..., PreloadReason, ... , int)`，该桥最终
`MutableStateFlow.setValue(b5h0(..., list, index, ...))`：

| 入口 | 作用 | 原 1.4.7 Hook 是否覆盖 |
|---|---|---|
| `s` replaceItems | 首屏/刷新替换列表 | 是 |
| `u` seedAnchorItem | 入口埋 route card / sub anchor（点击进入的“影视”锚点卡由 `StoryFeedLifecycleCoordinator.prepareLocked` 走这里） | 否 |
| `b` appendItems / loadMore | 追加下一页 | 否 |
| `k` prependItems / loadPrevious | 前插上一页 | 否 |
| `g` insertItems | `StorySpaceAdService` 插入空间广告卡 | 否 |
| `f` focus | 聚焦时更新列表 | 否 |

因此 1.4.7 的 `StoryComposeFilter` 只过滤了首屏 `s` 批次，入口埋入的影视卡与后续加载、空间广告
全部绕过。1.4.8 改为**同时 Hook 静态 `A` 与实例 `s`**：`A` 第 1 参（索引 1）是 List、第 2 参（索引 2）
是初始 index，过滤 List 并按“当前 index 之前被剔除的条数”修正 index，覆盖全部六个入口。

### 4.2 新条目的广告/内容类型权威判据：`BusinessKind`

新条目 `o5q2` 不再使用旧 `StoryDetail.adInfo.feedIsAd`：

- `o5q2.g` 为业务对象 `ldn`，`ldn.d` 是公开枚举 `com.bilibili.story.item.api.BusinessKind`；
- `jaq2` 映射：`vertical_pgc`→`OGV`（影视/番剧）、`vertical_live`→`LIVE`、
  `vertical_course`→`CHEESE`、`vertical_preview_av`→UGC+`StoryItemKind.PREVIEW`；
  `vertical_ad_av` / `vertical_ad_live` / `vertical_ad_picture` /
  `vertical_ad_placeholder_rewarded` 在 `ad_info` 非空时→`AD`，`vertical_iaa_rewarded`→`AD`；
- 宿主自己也以 `BusinessKind.AD` 判定广告（`StoryFeedAdBridge`、`v9q2` 等）；
- `o5q2.T` 是 `ad_info` 原始 JSON（键为 `nature_ad` / `creative_id` / `extra.track_id` 等），
  不包含旧 `feedIsAd`，所以之前的 JSON 字面量匹配不可靠。

1.4.8 的 `StoryContentFilter` 改为结构扫描条目对象及其嵌套业务对象中的
`*BusinessKind` / `*StoryItemKind` 枚举值作主判据，旧的 `goto` / `gotoType` 字段值扫描保留用于
兼容旧模型；`StoryComposeFilter.isAdItem` 以 `BusinessKind.AD` 为主判据（旧
`StoryAdFilter.isAd` 与 JSON 标记作为兼容兜底）。

### 4.3 漏网广告自动跳过（Compose 新播放器）

旧 `StoryAdSniper` 依赖 `RecyclerView`，在新 `StoryVideoCmpActivity` 上找不到列表，无法跳过漏网广告。
1.4.8 新增 Compose 兜底：

- Hook 可读类 `com.bilibili.story.page.content.FeedSwipeDriver` 的 `(PagerState, CoroutineScope)`
  构造器（及 `boolean(int)` / `void(float)` 方法）捕获 driver，反射读取其中的 `PagerState`；
- `FeedSwipeDriver` 的 `boolean(int)` 方法（结构匹配：返回 boolean、单 int 参）是程序化翻页：
  `currentPage + delta` 后调用 `PagerState.animateScrollToPage(...)`；
- 主线程每 350ms 检查一次：仅当顶层 Activity 是 `StoryVideoCmpActivity`、`storySkip` 开启、
  `PagerState.isScrollInProgress()==false`、当前页对应条目 `isAdItem` 为真时，调用该 driver
  的 `boolean(1)` 跳下一页；同一广告最多尝试 3 次、间隔 ≥700ms，成功后按 `storyToast` 显示
  `检测到广告，已跳过！FUCK BILI ADS！`；
- 旧 `StoryAdSniper` 收到 `StoryVideoCmpActivity` 的 attach 时直接跳过旧 RecyclerView 会话，避免
  每 10 秒输出 `story list not found`。

### 4.4 首页广告标识补齐

19:04 日志出现 `标识未替换: cm_double_v9`、`cm_double_v9:74`、`ad_inline_av`，为首页双列广告卡。
`BiliGsonLobotomy.shouldReplaceIdentifier` 由仅 `ad_av/cm_v2/cm` 扩展为**纯值** `cm_*` / `ad_*`
（仍严格排除含 `:` 的复合 viewType，如 `cm_v2:3`、`cm_double_v9:74`，并保留 `advertisement`
等普通字符串不动）。

### 4.5 1.4.8 验证范围

- 单测：22 个套件、107 项全部通过（新增 BusinessKind/PREVIEW/AD、静态 A 桥、ad_* 前缀等测试）。
- 9.26.0 真机：1.4.8 为 **尝试修复版**，通过 Actions `workflow_dispatch` 构建并下载
  `FuckBiliAds-1.4.8-pre.apk`（不创建 Release、不打 tag），效果待用户测试反馈。

### 4.6 1.4.9：修复模块更新重载后无法进入模块设置

现象：模块更新后 `UpdateRestart` 用 `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_CLEAR_TASK` 重建宿主任务；
若重载前打开过设置对话框，静态字段 `FbaSettings.current` 仍指向旧 Dialog。旧 Dialog 的
`isShowing()` 可能继续为 true（窗口和 Activity 已销毁），`FbaSettings.show()` 一直提前返回，点击
「我的 → FuckBiliAds」再无响应。1.4.9 修复：

- `FbaSettings.show()` 先校验 `current` 所属 Activity 是否仍在、未 finishing/destroyed，且窗口
  DecorView 仍 attached；陈旧引用会被清空并 dismiss，再正常创建新设置对话框；
- 设置 Dialog 注册 `OnDismissListener`，关闭后清理 `current`；
- `UpdateRestart.restart()` 在重建宿主任务前调用 `FbaSettings.dismissActive()`，主动关闭仍显示的
  设置弹窗，避免跨任务重建残留（同时消除 WindowLeaked 风险）。

版本号升至 `1.4.9 / 10409`；本版通过 Actions `workflow_dispatch` 仅构建下载，不创建 Release、不打 tag。

## 5. 1.5.0：拦截非 WiFi 流量消耗浮窗 / 免流引导广告

现象：9.26.0 普通视频使用移动数据播放时，出现类似暂停广告浮层的流量消耗提示/免流引导
广告。排查 9.26.0 dex 后确认新版播放器（theseus2）的流量提示已迁移：

- `com.bilibili.ship.theseus2.united.player.mediaplay.network.NetworkShowToastService`
  的 `g()` 触发 `tryToShowFreeDataGuideToast`，最终通过 `PlayerToastService` 在播放器左侧
  展示 `NetworkFreeDataGuideContent` 浮窗 8 秒（标题/描述/“开通免流服务”按钮来自
  `TFInfo` 的 `z3` 内容，带关闭箭头）；`c/d/e/f` 是 suspend 的流量提示方法，分别显示
  “非Wi-Fi播放，当前清晰度播完约为%1$sM流量”等蜂窝提示、免流提示及免流失败提示。
- 旧 `FreeDataToastSniper` 的 DexKit 特征只搜索旧包名
  `com.bilibili.ship.theseus.united...` 并且只 Hook 旧方法 `f`，无法命中 9.26 的
  theseus2 新类。
- 新版 Compose 全屏网络限制层 `TheseusNetworkLimitedWidget` 由
  `PlayerNetworkLimitService`（状态类 `oyt1`）驱动，文案含“当前为非WiFi环境”/“流量消耗”，
  按钮为“开通免流 / 继续播放”；点击继续会调用状态中的 `Function1<Boolean, Unit>` 回调并
  取消请求任务、释放浮层。
- 旧播放器 `PlayerNetworkService.m(String, boolean, boolean)` 也会弹出与流量消耗相关的
  `PlayerToast`。

1.5.0 修复：

- `FreeDataToastSniper.hookEarly()` 在启动早期同时匹配 theseus2 与 theseus1 的
  `NetworkShowToastService`（按结构：无参 void 方法 = 免流引导触发；返回 `Object` 且参数
  含 `Continuation`/`ContinuationImpl` 的 suspend 方法 = 各种流量提示/免流提示）；在
  `FbaPrefs.blockPlay()` 开启时直接拦截为 no-op / `kotlin.Unit`，不再进入
  `PlayerToastService` 排队；旧混淆回退路径继续保留。
- 旧播放器的 `PlayerNetworkService.m(String, boolean, boolean)` 一并拦截。
- 对 `PlayerNetworkLimitService` 的状态更新方法（唯一接收状态对象的 void 单参方法）安装
  Hook：当状态携带继续播放回调时，在主线程 50ms/350ms/900ms 触发该回调（传 `false`，
  不修改宿主“移动网络自动播放”偏好）并清除浮层标志，达到自动“继续播放”且不显示
  非 WiFi 流量浮层的效果。
- 全部拦截受 `FbaPrefs.blockPlay()`（设置中的「播放页与暂停页广告」）控制，关闭开关后恢复
  宿主原行为；`MainHook` 在早期阶段提前安装，DexKit 阶段仍保留旧版兜底安装。
- 版本号升至 `1.5.0 / 10500`。

验证：新增 `FreeDataToastSniperTest` 3 项（无参 void 引导触发、suspend 方法形状、
旧播放器方法形状）；单测 23 个套件 110 项全绿；本地 `assembleDebug` 与 `assembleRelease`
编译通过。9.26.0 真机：待验证。

## 6. 1.5.2 最新适配汇总（9.25 / 9.26）

截至 `1.5.2 / versionCode 10502`（2026-12-31），9.25.0 与 9.26.0 已纳入以下适配：

| 能力 | 9.25.0（9250300） | 9.26.0（9260100） |
|---|---|---|
| 首页列表 Hook | `getState() -> us12.a -> g0h0`，`I1` 11 参桥结构匹配 | `getState() -> ma22.a -> c5h0`，`I1` 11 参桥结构匹配 |
| 首页推荐类型过滤（广告/漫画/番剧/直播等 13 类） | `HomeTagFilter` + `HomeContentFilter`；`goto=comic` 显式漫画分支（`hzl2`） | `HomeTagFilter` + `HomeContentFilter`；`goto=comic` 显式漫画分支（`jhm2`）、Gson 混淆字段按 getter/注解读取 |
| 漫画卡片兜底 | `bilibili://comic/...` / `manga.bilibili.com` 路由；精确「漫画」样式角标 | 同左；另支持 `BasePegasusData` 新卡片结构 |
| 暂停页 / 视频下方广告 | theseus2 流程适配，旧播放器 Hook 保留 | theseus2 + Compose 新流程适配 |
| 小视频（Compose 播放器） | `StoryComposeFilter` 同时 Hook 静态 A 桥与实例 s；`BusinessKind` 判据；漏网广告跳过 | 同左 |
| 移动网络流量提示 / 免流引导 | theseus2 / theseus1 `NetworkShowToastService` 与 `PlayerNetworkLimitService` 适配 | 同左 |
| 广告标识与主页广告 | `BiliGsonLobotomy` 纯值 `cm_*` / `ad_*` 替换，运行时遵循 `blockFeed` | 同左；首页广告卡 `getBizType()==AD` / `ad_info` / `cm_info` 判定 |
| 版本验证 | 1.4.7 真机安装冒烟通过；后续版本基于同构核对与用户反馈 | 结构核对完成；部分 1.4.x/1.5.x 测试日志来自用户设备，1.5.2 真机持续回归 |

最新测试包（Actions 仅构建，不创建 Release / tag）：`work/ci-1.5.2/FuckBiliAds-1.5.2.apk`
（`versionCode=10502` / `versionName=1.5.2`，正式签名 `CN=FuckBiliAds`）。单测 24 套件 121 项全绿，
`assembleDebug` / `assembleRelease` 编译通过；9.25 / 9.26 最新版真机结果欢迎继续反馈。
