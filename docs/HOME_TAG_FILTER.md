# 首页按标签屏蔽（逆向记录）

对象：B 站 9.23.0（`9230300`，`work/reverse/bili-9.23.0.apk`）首页推荐流。9.25.0 仍保留同名
Pegasus 包结构，但卡片实现类会随版本变化，因此模块内不写死混淆类名。

## 1. 每个视频的标签在哪

首页推荐流的卡片由 `com.bilibili.pegasus.request.PegasusGsonParser`（`TypeAdapter<PegasusHolderData>`）
逐张解析；实测双列视频卡为 `kdk2`，单列 `k521`，直播卡 `cek2`，竖屏/内嵌卡为同结构变体。

每个视频卡有两组标签：

### 1.1 卡片上显示的标签（推荐/角标文字）

以双列卡 `kdk2` 为例：

| JSON 字段（`@SerializedName`） | 类型 | 含义 |
|---|---|---|
| `rcmd_reason_style` | `gjr2` | 推荐理由胶囊，例如 `竖屏`、`综艺热门榜NO.8` |
| `badge_style` | `gjr2` | 卡片徽标 |

`gjr2` 的 `text` 字段（`@SerializedName("text")`）就是屏幕上的文字，另有 `text_color`、
`bg_color`、`icon_url`、`uri/event` 等样式字段。单列 `k521` 与其它卡片里对应字段使用
`com.bilibili.adcommon.data.model.FeedTag`，同样是 `text` 字段；9.25.0 的 API 模型使用
`com.bilibili.pegasus.api.modelv2.Tag`。

模块按 JSON 名集合 `badge_style`、`rcmd_reason_style`（含 `_2/_3`）、
`left_bottom_rcmd_reason_style`、`off_badge_style`、`cover_badge_style` 读取 `text`，
同时兼容 Gson `@SerializedName` 与 Fastjson `@JSONField` 注解，不依赖混淆后的 Java 字段名。

### 1.2 视频内容标签

普通视频卡（`goto=av`）的 `uri` 形如：

```
bilibili://video/<aid>?cid=<cid>&player_preload=<URL 编码的 JSON>&...
```

`player_preload` 解码后是一个大 JSON，其中 `qn_feature` 字段的值是**一段被转义的 JSON
字符串**，再解析后包含以下标签字段（均可能是逗号分隔的多个值）：

`topic`、`sub_topic`、`tag`、`ai_tags`、`creation_tags`、`general_tags`、`ip_tags`

示例（9.23.0 实测卡片）：

```
topic=知识, sub_topic=社会观察
tag=吃瓜第一线,勇哥,汉林仕,林市长,...
ai_tags=知识-社会观察-社会事件,人工智能-aigc-其他ai生成内容
creation_tags=知识-解读评析,人工智能-aigc
```

竖屏 Story 卡（`goto=vertical_av`、`uri=bilibili://story/...`）的 `uri` 不带
`player_preload`，只有卡片上的 `竖屏` 等显示标签；直播卡（`cek2`）没有内容标签。
因此模块同时匹配两组标签，任一规则命中即隐藏整张卡片。

## 2. 首页列表的数据流（9.23.0）

```
PegasusFragment
  └─ PegasusViewModel (com.bilibili.pegasus.vm)
       ├─ StateFlow<pg02> : b.a a -> mfg0 (FeedState)
       │                     mfg0.a     -> List<PegasusHolderData>   // 卡片列表
       ├─ RefreshCompleteAction / LoadMoreCompleteAction / SupplementAction
       │     reducer 每次刷新、加载更多、补充内容时 new mfg0(list, updateAction, recyclerAction, anim)
       └─ Flow<mfg0> -> PegasusFragment$initFeeds$3$1 collector
             adapter(ya02).c.clear(); addAll(mfg0.a);
             有 updateAction 就调用宿主 notify，否则 DiffUtil.calculateDiff(...).dispatchUpdatesTo(...)
```

- 排序/上限逻辑在 `PegasusViewModel.M0`（reducer）：刷新时把新响应插到列表头；加载更多时
  `iIntValue = qf02.a.value - 当前列表长度`，从响应里截取 `iIntValue` 条追加，并插入
  `footer_loading` 占位（`j5y0` action）。
- 触发加载更多：`PegasusFragment` 给 RecyclerView 挂 `w1i1` 滚动监听，接近底部时调用
  `h1v` lambda → `PegasusViewModel.I1(vm, false, PegasusFlush.PULL_UP, null, null, null, null,
  windowSizeType, pegasusFragment.Vf(), null, 316)`。这是 Kotlin 默认参数生成的静态桥方法。

## 3. 模块实现（`HomeTagFilter` / `HomeTagMatcher` / `HomeTagFilterConfig`）

1. **定位（无固定混淆名）**
   - `PegasusViewModel` 用可读类名加载，`getState()` 返回 `pg02`；
   - 在 `pg02` 字段中按结构找 `mfg0`：同时含 `List` 字段、`boolean` 字段、两个
     `kotlin.jvm.functions.Function1` 字段的类；
   - 取它的 `(List, Function1, Function1, boolean)` 构造器做 Hook；
   - 取 `PegasusViewModel` 的静态 11 参默认参数桥（第 1 参为 ViewModel、第 3 参为枚举、
     第 8/9 参为 int、最后为默认参数掩码）做 Hook，记录 vm 与宿主传入的窗口/页面参数。
2. **过滤**
   - `mfg0` 构造前遍历列表：从每个卡片的样式对象 `text` 与 `uri→player_preload→qn_feature`
     取标签，按规则（完全匹配/包含关键字，忽略大小写）命中则剔除；
   - 保留列表放进新的 `ArrayList`，不修改宿主列表；有剔除时把构造器第 2 参
     `updateAction` 置 null，让 collector 走 DiffUtil，避免宿主按未过滤长度做增量 notify；
   - 过滤后状态列表变短，reducer 的 `qf02.a.value - size` 会自然多取一些响应条目。
3. **补拉**
   - 记录 `pendingRemovals`（被剔除的空位）、`displayedCards`（当前真实内容卡数，排除
     `footer_loading` / `pull_down_tip` 占位）、`awaitingResponse`；
   - 响应完成后若仍有空位，450 ms 后在主线程反射调用捕获到的 `I1`（`false`, `PULL_UP`,
     宿主上次的窗口/页面参数, 掩码 316）触发一次额外加载更多；宿主自己的滚动加载也会被计入；
   - 每次响应按新增的保留卡片抵减 pending，并加上本页新剔除数；连续补拉上限 3 页，
     单次等待响应超时 6 s，宿主刷新/加载标志为真时最多退让约 4 s，避免死循环或与宿主抢占。
4. **配置**（`HomeTagFilterConfig`）
   - 偏好文件 `fuck_bili_ads_home_tag_filter.xml`（宿主私有存储），字段 `enabled`、`rules_json`；
   - 规则 `{text, exact}`：`exact=true` 完全匹配整个标签，`false` 为包含关键字；
     比较前 trim 并转小写（`Locale.ROOT`）；默认关闭且无规则；修改后下拉刷新首页生效。

## 4. 实测记录（2026-12-27，PGZ110 / Android 15 / B 站 9.23.0 / LSPosed 2.2.1）

- 安装日志：`HomeTagFilter.FeedState -> mfg0#<init>(java.util.List,kotlin.jvm.functions.Function1,kotlin.jvm.functions.Function1,boolean)`；
  `HomeTagFilter.LoadTrigger -> static com.bilibili.pegasus.vm.PegasusViewModel#I1(...)`；
  `[TAG] 首页标签屏蔽已安装: state=mfg0 trigger=I1`。
- 开启规则「竖屏（完全匹配）」「游戏（包含关键字）」并刷新首页：
  - `[TAG] 首页按标签屏蔽 2 条: 标签「竖屏」 ← 检测到变砖自动播放坠机音效😂听完感…；…`
  - `[TAG] 首页按标签屏蔽 2 条: 标签「游戏」 ← 我把《我的世界》从 610MB 压到…；…`
    （该标题本身不含“游戏”，命中来自内容标签）；
  - 自动出现 `[TAG] 补拉首页视频（第 1 页）` → 第 2 页 → 第 3 页 → “已连续补拉 3 页，暂停继续补拉”；
  - 首页截图中右上角游戏中心隐藏、可见卡片中不再出现带「竖屏」标签的视频。
- 设置页关闭开关再下拉刷新：日志无新 `[TAG]` 记录，首页重新出现带「竖屏」标签的视频。
- 设置对话框新增 `CPU` 规则后 `rules_json` 落盘为
  `[{"text":"竖屏","exact":true},{"text":"游戏","exact":false},{"text":"CPU","exact":false}]`。

## 5. 单元测试

`app/src/test/java/com/fuck/bili/ads/HomeTagMatcherTest.java`（10 项）：真实形态
`player_preload/qn_feature` 解析、URL 编码查询参数、破损输入容错、完全匹配/包含关键字/
大小写、空规则校验、迷你 JSON 解析（嵌套、转义、Unicode）、占位卡片识别。
总计 19 个测试套件 93 项全部通过。

## 6. 主页推荐类型过滤（1.5.1，issue #13 起）

### 6.1 新老宿主结构核对（9.23 / 9.25 / 9.26）

- 三版的 Pegasus 列表结构均可被 `HomeTagFilter` 现有结构匹配命中：
  - 9.23：`PegasusViewModel.getState() -> pg02.a -> mfg0`；
  - 9.25：`getState() -> us12.a -> g0h0`；
  - 9.26：`getState() -> ma22.a -> c5h0`。
  三者均为 `List` + `boolean` + 两个 `Function1` 字段，四参构造器
  `(List, Function1, Function1, boolean)` 与静态 11 参 `PegasusViewModel.I1` 桥均一致。
  注意 `work/reverse/dex` 实际是 9.25 样本，9.23 样本在 `work/reverse/dex923`；9.26 在
  `work/reverse/v926/dex`。
- 9.26 首页元素不是 `BasicIndexItem`，而是实现 `BasePegasusData` 的 Gson 类（`ihm2` 双列、
  `tx21` 单列、`mb4` 广告卡等），三版统一通过 getter/JSON 名字段读取 `card_type`、`goto`、
  `card_goto`、`uri`、`ad_info`、`cm_info`、`is_ad`、`rcmd_reason_style` 等；
  模块不依赖任何混淆类名。
- `BiliGsonLobotomy` 仍会 hook `mb4` 的 String getter；广告卡先按 `getBizType()==AD` /
  `getAdInfo()!=null` 判定，不能依赖被改成 `unknown` 的 `cardGoto/cardType`。
  `BiliGsonLobotomy` 现在运行时检查 `FbaPrefs.blockFeed()`，关闭主页广告后不再改写标识。

### 6.2 漫画卡判定（issue #13）

- 9.25 / 9.26 的漫画推荐卡走标准双列 `small_cover_v2` holder，宿主显式分支是顶层
  `goto == "comic"`（9.26 `jhm2.onBindViewHolder`、9.25 `hzl2.onBindViewHolder` 均比较
  `getGoTo()` 与 `"comic"`）。
- 兜底：外层 URI 的 scheme+host+path 精确匹配 `bilibili|activity://comic/...` 或
  `https://manga.bilibili.com/...`；旧版无 `goto=comic` 时再读取样式角标
  `rcmd_reason_style` / `badge_style` 等的 `text`，**精确等于**「漫画」或「漫畫」。
- 防误判：不使用标题/UP 名/内容标签（`tag`、`tags`、`player_preload` 的 `tag/ai_tags/...`）
  判定漫画；若 `goto/cardGoto` 是 `av/live/bangumi/pgc/article/picture/...` 等明确非漫画类型，
  不采用角标兜底。`small_cover_v10` 不做单独漫画判据（可能是其他无统计小封面卡变体）。

### 6.3 推荐类型位与判据

`HomeContentFilter` 提供 13 个位，`DEFAULT_MASK = AD`（只有广告默认屏蔽）：

| 位 | 中文 | 主判据（字段/URI） |
|---|---|---|
| `AD` | 广告 | `getBizType()==AD`、`adInfo/cmInfo`、`isAd/isAdLoc`、`cardType=cm_*/ad_*`、`cardGoto=av_ad/ad_ugc` |
| `MANGA` | 漫画 | `goto=comic`、`comic/manga` URI、精确「漫画」角标 |
| `PGC` | 番剧 / 影视 | `goto/cardGoto=bangumi/pgc/ogv/bangumi_rcmd`、`cardType=ogv_small_cover`、`bilibili://bangumi` / `pgc` |
| `LIVE` | 直播 | `goto/cardGoto=live`、`bilibili://live/` |
| `COURSE` | 课程 | `goto=ketang`、`cheese`/`ketang` URI、`bilibili://cheese/` |
| `ARTICLE` | 专栏 / 文章 | `goto=article/article_s`、`bilibili://article/` / `/read/` |
| `OPUS` | 动态 / 图文 | `goto=opus/dynamic/picture`、`bilibili://opus/` / `dynamic/` |
| `TOPIC` | 话题 / 活动 / 专题 | `goto=topic/special/special_s/activity/hot_card`、`hot_topic_list`、活动/专题路由 |
| `GAME` | 游戏 | `goto=game/game_center`、`bilibili://game/` / `game_center/` |
| `MALL` | 会员购 / 商城 | `goto=mall`、`bilibili://mall/` |
| `COLLECTION` | UP主 / 合集 / 榜单卡 | `cardType=up_rcmd_cover/up_small_cover/multi_item*/two_item_h_v1/three_item_*/rcmd_one_item/popular_top_entrance` |
| `STORY` | 竖屏 / 小视频 | `goto=vertical_av/vertical_preview_*/story_item/ai_story`、`cardType=story_item/story_v2`、`bilibili://story/` |
| `BANNER` | 横幅 / Banner | `goto=banner`、`cardType=banner_* / overseas_banner* / top_stick` |

普通 `goto=av` / `ugc` 视频、辅助/占位卡（`footer_*`、`pull_down_tip_*`、`dislike_*`、`select`、
`notify_tunnel_*` 等）与未知新卡始终保留。类型与标签同时命中时只移除一次、只计一次补拉空位。

### 6.4 配置与设置页

- 沿用 `fuck_bili_ads_home_tag_filter`：
  - 旧键 `enabled` / `rules_json` 保留，原标签/关键词规则不变；
  - 新增 `type_enabled`（默认 `true`）与 `content_mask`（默认 `1` = 仅广告）；
  - 旧两参 `save(enabled, rules)` 保留并保留类型设置；新增 `saveTypes` 两参/四参 `save`，
    `Snapshot.tagsActive()/typesActive()/active()` 分别判断标签/类型/任一激活。
- 设置面板新增独立「主页推荐」分区（仅手机版）：总开关「按类型过滤主页推荐」+ 13 类复选
  + 「按标签 / 关键词屏蔽首页视频」入口；原「界面与手势」里的标签入口已移入该分区。
- 广告复选框与 `FbaPrefs.blockFeed()` 联动；`blockFeed=false` 时列表层不会删除广告。
  自动补拉复用原 `pendingRemovals / MAX_REFILL_PAGES=3` 状态机。
- 日志：`[TAG] 首页按类型/标签剔除 N 条: 类型「漫画」 ← 标题…`。

### 6.5 验证

- `HomeContentFilterTest`（新增 11 项）：漫画 goto/URI/角标兜底、防标题/内容标签/普通视频 URI
  误判、广告优先级与全部标记、混淆注解字段与 getter 改写兜底、13 类结构判据、默认掩码与标签、
  未知卡保留。
- 全量单测见本次提交说明；9.26 真机尚未验证（本机无设备）。

## 7. 1.5.2

- 设置页「主页推荐」中的推荐类型多选收进可折叠的「屏蔽的推荐类型」栏（默认收起，
  副标题显示当前已选类型）；总开关与标签/关键词入口保持直接可见。
- LSPatch 修补包模式提示由「每个模块版本弹一次」改为「无论模块如何更新，只弹一次」：
  沿用 `patch_mode_notice_version` 偏好键，`0` 表示未弹过，任意正数表示已弹过
  （包含旧版本写入的 versionCode，因此升级后不会再次弹）；弹窗展示前即写入标记，
  按返回键/点外部关闭也计为已弹。
