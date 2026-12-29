# AO3 Application

非官方 AO3（Archive of Our Own）第三方 Android 阅读器。Kotlin + Jetpack Compose 编写，抓取 AO3 页面解析后用原生界面呈现，专注一件事：**把你爱看的文存到本地，随时离线读**。

> 本项目与 OTW（Organization for Transformative Works）及 AO3 官方无任何关联，是非商业的个人项目。

[下载最新正式版](https://github.com/45651454/AO3-Application/releases/latest/download/app-release.apk) · [查看更新记录](https://github.com/45651454/AO3-Application/releases)

<!-- 截图占位：上传后取消注释
<p align="center">
  <img src="docs/screenshots/browse.png" width="24%" />
  <img src="docs/screenshots/detail.png" width="24%" />
  <img src="docs/screenshots/reader.png" width="24%" />
  <img src="docs/screenshots/library.png" width="24%" />
</p>
-->

## 功能

**浏览**
- 默认用内置网页加载搜索结果、作品详情和正文，自动转入原生界面。遇到验证或内容确认时会显示 AO3 网页。
- 关键词搜索作品（标题、作者、摘要）
- 排序方式可选，「仅完结」筛选
- 点击标签进入标签浏览页，分页加载下一页

**作品详情**
- 完整标签、分级、警告、字数与章节数等统计
- 简介 + 章节列表，直接进入阅读

**阅读**
- 全文阅读，自动记录阅读进度
- 「继续阅读」回到上次位置

**书库**（全部本地存储，无需登录）
- **收藏** — 收藏作品，可打标签并按标签筛选
- **历史** — 阅读历史与进度
- **标签** — 收藏常用标签，一键回到该标签的浏览页
- **已下载** — 离线阅读正文，查看简介、标签和统计。旧版下载在联网时打开一次作品详情，成功加载后会自动补齐资料。

**设置**
- 在「访问方式」中选择内置网页、原生请求或系统浏览器搜索
- 按作品分级设置浏览列表的可见范围
- 主题：跟随系统 / 浅色 / 深色
- 数据导出与导入：收藏、历史、标签收藏导出为 JSON，换机时导入

## 设计取舍

- **本地书库。** 使用书库无需登录，收藏、历史和阅读进度保存在设备上。内置网页与系统浏览器使用独立的会话。
- **请求节奏。** 原生网络客户端的请求至少间隔 1 秒。内置网页和系统浏览器由各自的浏览器引擎加载。
- **解析 HTML 而非调用 API。** AO3 没有公开 API，本项目用 Jsoup 解析页面，因此 AO3 改版可能导致解析失效。

## 构建

需要 JDK 17 或 21 与 Android SDK 37。

```bash
./gradlew assembleDebug
```

产物在 `app/build/outputs/apk/debug/`。`local.properties` 需指向你的 Android SDK 路径，Android Studio 首次打开项目时通常会自动生成。

## 技术栈

| | |
|---|---|
| 语言 | Kotlin 2.2.10 |
| UI | Jetpack Compose + Material 3 |
| 网络 | WebView、Custom Tabs、OkHttp 4.12 和 Jsoup |
| 序列化 | kotlinx.serialization JSON |
| 存储 | SQLite（书库数据）+ SharedPreferences（设置） |
| 最低版本 | Android 7.0（API 24） |
| 目标版本 | API 36 |

## 免责声明

本项目为非官方粉丝作品，与 OTW / AO3 无关联，未获其授权或认可。作品内容版权归各自原作者所有。使用本应用时请遵守 [AO3 服务条款](https://archiveofourown.org/tos)。

---

## English

An unofficial AO3 (Archive of Our Own) client for Android, written in Kotlin with Jetpack Compose. Search and read works, track reading progress, and keep a local library of favorites, history and tags. Downloads include the text, summary, tags and statistics for offline use. The default mode loads pages through Android WebView and displays them in the app. You can switch to native requests or browser search in Settings.

Not affiliated with, endorsed by, or connected to the OTW or AO3. Licensed under the [MIT License](LICENSE).
