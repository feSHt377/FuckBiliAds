<div align="center">

<img src="docs/icon.png" width="128" alt="FuckBiliAds" />

# FuckBiliAds

**哔哩哔哩 Xposed 去广告模块 · 手机版与 HD 通用**

[![release](https://img.shields.io/github/v/release/feSHt377/FuckBiliAds?color=ff2d55)](https://github.com/feSHt377/FuckBiliAds/releases/latest)
[![stars](https://img.shields.io/github/stars/feSHt377/FuckBiliAds?label=stars&color=ff2d55)](https://github.com/feSHt377/FuckBiliAds/stargazers)
[![downloads](https://img.shields.io/github/downloads/feSHt377/FuckBiliAds/total?color=00aeec)](https://github.com/feSHt377/FuckBiliAds/releases)
[![last commit](https://img.shields.io/github/last-commit/feSHt377/FuckBiliAds?label=%E4%B8%8A%E6%AC%A1%E6%8F%90%E4%BA%A4&color=ff2d55)](https://github.com/feSHt377/FuckBiliAds/commits/main)
[![xposed repo](https://img.shields.io/badge/Xposed%20Repo-listed-00aeec)](https://modules.lsposed.org/module/io.github.fesht377.biliads/)
![host](https://img.shields.io/badge/host-9.26.0%20%2B%20HD%202.5.1-00aeec)
![platform](https://img.shields.io/badge/platform-Android%208.0%2B-3ddc84)
![framework](https://img.shields.io/badge/LSPosed%20%2F%20LSPatch-API%20102-3ddc84)
![ai assisted](https://img.shields.io/badge/AI--assisted-development-f39c12)

</div>

---

## 这是什么

面向哔哩哔哩 Android 客户端的 Xposed 去广告模块，手机版与 HD 通用。
开屏、信息流、播放页、直播间、小视频、关注页的广告都收在这一个模块里，不用为不同广告位装好几个；
两端共用同一套设置页、日志和更新检查。

基于 [fredoseep/biliDanmuCheck](https://github.com/fredoseep/biliDanmuCheck) 二次开发，独立维护。

## 功能覆盖

| 能力 | 说明 |
|---|---|
| 开屏 | 商业、品牌、热开屏一并拦截；已缓存的素材同样不展示 |
| 主页信息流 | 独立「主页推荐」分区：可分别屏蔽广告（默认）、漫画、番剧/影视、直播、课程、专栏、动态、话题活动、游戏、商城、UP主/合集、竖屏小视频、Banner，并保留标签/关键词规则 |
| 播放页 | 播放器下方推广位与暂停页广告 |
| 直播间 | 直播间内广告位清理 |
| 小视频 | 命中广告立即跳过；也可把广告卡从播放列表彻底剔除，直播 / 影视 / 课程 / 预览可分别选择 |
| 关注页 | 广告与抽奖动态 |
| 分项开关 | 开屏 / 信息流 / 播放页 / 直播间 / 关注页可分别关闭，默认全开 |
| 设置入口 | 「我的 → 更多服务 → FuckBiliAds」，手机版与 HD 位置一致 |
| 日志与诊断 | 文件 + logcat 双写，设置页可查看、导出、清空 |
| B站更新 | 可选接管宿主内置更新：默认走官方安装；开启后把安装包保存到 `Download/FuckBiliAds/` 并交给 LSPatch 修补 |

完整变更见 [Releases](https://github.com/feSHt377/FuckBiliAds/releases)；日常改动见 [提交记录](https://github.com/feSHt377/FuckBiliAds/commits/main)，页首徽章会显示上次提交时间。

## 界面

设置入口：**我的 → 更多服务 → FuckBiliAds**。以下截图来自模块 1.4.5 / 哔哩哔哩 9.24.0。

| 广告拦截 | 小视频广告与更多选项 | 界面与手势 |
|:---:|:---:|:---:|
| <img src="docs/screenshots/settings-adblock.png" width="240" alt="广告拦截"> | <img src="docs/screenshots/settings-story.png" width="240" alt="小视频广告与更多选项"> | <img src="docs/screenshots/settings-interface.png" width="240" alt="界面与手势"> |
| 开屏 / 主页 / 播放页 / 直播间 / 关注页广告可分别开关 | 自动跳过、列表剔除、剔除提示、自定义剔除类型与分享面板入口 | 底栏入口显示、简介复制、竖屏头像进入 UP 主页 |

| 启动页 | B站更新 | 日志管理与运行诊断 |
|:---:|:---:|:---:|
| <img src="docs/screenshots/settings-splash.png" width="240" alt="启动页"> | <img src="docs/screenshots/settings-host-update.png" width="240" alt="B站更新"> | <img src="docs/screenshots/settings-logs.png" width="240" alt="日志管理与运行诊断"> |
| 启动页配色、隐藏品牌立绘、启动加载提示 | 默认走官方安装；开启后把 B 站更新包保存到 `Download/FuckBiliAds/` 并交给 LSPatch 修补 | 查看 / 导出 / 清空日志，Hook 安装状态、小视频扫描与剔除统计 |

<p align="center">
  <img src="docs/screenshots/settings-about.png" width="240" alt="关于模块">
  <br>
  <b>关于模块</b>：模块版本、宿主版本、小视频 Hook 状态与日志路径。
</p>

此外还有「模块更新」（GitHub Releases 自动检查、测试版渠道、手动检查）与「调试工具」（标记当前条目、复制页面诊断、测试 Toast 等）分组。

## 安装

1. 安装模块 APK：从 [Releases](https://github.com/feSHt377/FuckBiliAds/releases) 下载 `FuckBiliAds-*.apk`，
   或在 LSPosed 管理器的「模块仓库」搜索 `FuckBiliAds` 在线安装。
2. 在 Xposed 框架中启用，二选一：
   - **有 Root**：LSPosed 中启用本模块，作用域勾选「哔哩哔哩」（HD 用户勾「哔哩哔哩HD」）；
   - **无 Root**：用 [LSPatch](https://github.com/LSPosed/LSPatch) 把本模块补进哔哩哔哩。
3. 强制停止哔哩哔哩后重新打开。
4. 进入「我的 → 更多服务 → FuckBiliAds」，按需调整各项开关。

遇到问题、需要看日志或手动排查时，见 [详细安装与使用](docs/USAGE.md)。

## 兼容性

| 宿主 | 版本 | 状态 |
|---|---|---|
| 哔哩哔哩 | **9.26.0（9260100）** | ✅ 1.5.2 适配：暂停页 / 视频下方 / Compose 小视频 / 移动网络流量提示 / 主页推荐与漫画过滤；结构基于 9.26.0 dex 核对，9.26 真机持续回归 |
| 哔哩哔哩 | **9.25.0（9250300）** | ✅ 1.5.2 适配：主页推荐与漫画过滤、新播放器广告拦截、小视频与流量提示；9.25 真机安装冒烟通过（1.4.7），最新版真机待回归 |
| 哔哩哔哩 | **9.24.0（9240300）** | ✅ 1.4.5 实测：日常使用正常，无崩溃 |
| 哔哩哔哩 | **9.23.0（9230300）** | ✅ 1.4.2 实测：注入、开屏拦截、竖屏小视频与分享标记清理正常，无崩溃 |
| 哔哩哔哩 | **9.19.0** | ✅ 实测：主页 / 直播间 / 竖屏小视频正常；分享标记清理经 1.4.2 验证 |
| 哔哩哔哩 | 9.18.0（9180300） | ✅ 日常使用实测正常 |
| 哔哩哔哩 | 9.17.0（9170300） | ✅ LSPatch 实测核心功能 |
| 哔哩哔哩 | 9.16.1（9161100）、9.15.0 | ✅ 实测 |
| 哔哩哔哩 HD | **2.5.1** | ✅ 开屏、我的页入口、播放页、信息流 |
| 9.14 及更早、9.20–9.22 | — | ⚠️ 未验证 |

- 9.23 宿主改了部分类名，「分享控制器」与「缓存开屏页创建」两个钩子失效，走既有兜底路径；实测分享标记清理与开屏拦截不受影响
- 9.25 / 9.26 起播放页、小视频与流量提示迁移到 theseus2 / Compose 链路：1.5.x 已适配暂停页与 UnderPlayer 广告、Compose 小视频剔除与跳过、移动网络流量消耗提示，以及主页推荐 13 类推荐类型过滤（含漫画）；9.26 首页卡片改为 Gson 混淆字段，模块按 getter / 注解结构读取，不写死混淆类名
- 9.26 卡片结构与播放页链路详见[9.26 兼容记录](docs/HOST_COMPAT_926.md)；主页推荐与标签过滤详见[主页过滤说明](docs/HOME_TAG_FILTER.md)
- Android 8.0+（minSdk 26），Xposed API 102（LSPosed 2.2.1+ 或 LSPatch）
- 模块包名 `io.github.fesht377.biliads`

## 文档

| 文档 | 内容 |
|---|---|
| [安装与使用](docs/USAGE.md) | 安装步骤、设置分组、日志、更新检查、已知限制 |
| [构建与发布](docs/BUILD.md) | 本地构建、签名、CI 流程、模块仓库同步、目录结构 |
| [小视频跳过原理](docs/STORY_SKIP.md) | 广告判定依据与剔除机制 |
| [主页推荐与标签过滤](docs/HOME_TAG_FILTER.md) | 主页 13 类推荐类型、漫画判定、新旧宿主卡片结构与配置 |
| [9.25 / 9.26 兼容记录](docs/HOST_COMPAT_926.md) | 新旧播放页、Compose 小视频、流量提示与首页卡片适配 |
| [Xposed 模块仓库](https://modules.lsposed.org/module/io.github.fesht377.biliads/) | LSPosed 管理器内在线安装与更新 |

## AI 辅助开发声明

⚠️ 本仓库的代码、注释与文档在 **AI（LLM 结对编程）辅助**下编写，并经人工审查、单元测试与 CI 构建校验。

- AI 生成内容可能存在错误或遗漏，采用前请按自身用途复核；
- 模块会注入并修改第三方应用（哔哩哔哩）的行为，使用风险自负，见[免责声明](#免责声明)；
- 发布产物一律由 GitHub Actions 构建与签名，本地构建包仅用于验证，不作正式版分发。

## 致谢

- 上游项目：[fredoseep/biliDanmuCheck](https://github.com/fredoseep/biliDanmuCheck)
- 弹幕 hash 解密算法：[esterTion/BiliBili_crc2mid](https://github.com/esterTion/BiliBili_crc2mid)
- 动态分析：[DexKit](https://github.com/LuckyPray/DexKit)

## 免责声明

本项目仅供**个人学习与技术研究**使用，请勿用于商业用途或二次分发。
使用本模块可能违反哔哩哔哩用户协议，由此产生的一切后果由使用者自行承担。
