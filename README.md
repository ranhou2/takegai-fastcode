# 取件快码（Takegai FastCode）

一个只做一件事的 Android 小工具：**把取件码、身份码、待取快递收进一个首页，点一下就到**。

- 只支持 Android（不兼容鸿蒙），minSdk 23 / targetSdk 34
- 三档同一套代码，通过 productFlavors 裁剪功能与权限
- 无广告、无登录注册、无统计 / 埋点 SDK
- 取件码、预设取件点、界面配置只存在本机 `SharedPreferences`（`fastcode_prefs`），`allowBackup=false`

## 界面预览（精简版，Compose + mochi-compose）

| 浅色 | 深色 | 深色设置 |
|---|---|---|
| ![浅色首页](docs/screenshots/lite-light.png) | ![深色首页](docs/screenshots/lite-dark.png) | ![深色设置](docs/screenshots/lite-dark-settings.png) |

## 下载安装

安装包在 [Releases](https://github.com/ranhou2/takegai-fastcode/releases/latest) 页面提供（同时附带 GitHub 自动生成的源码压缩包）：

| 档位 | 安装包 | 大小 |
|---|---|---|
| 专业版 | [takegai-pro-v3.7.11.apk](https://github.com/ranhou2/takegai-fastcode/releases/download/v3.7.11/takegai-pro-v3.7.11.apk) | 23.1MB |
| 标准版 | [takegai-standard-v3.7.11.apk](https://github.com/ranhou2/takegai-fastcode/releases/download/v3.7.11/takegai-standard-v3.7.11.apk) | 23.1MB |
| 精简版 | [takegai-lite-v3.7.11.apk](https://github.com/ranhou2/takegai-fastcode/releases/download/v3.7.11/takegai-lite-v3.7.11.apk) | 2.6MB |

- 支持 Android 6.0+（arm64）；三档包名不同，可同时安装
- 与旧版本同签名，可直接覆盖安装
- 本仓库源码中的个人链接 / 赞赏码为占位符；Releases 中的安装包是正式构建

## 三个档位

| 档位 | 包名 | 功能 |
|---|---|---|
| 专业版 `pro` | `com.takegai.fastcode` | 全部：取件码 + 读屏取码（无障碍 / Shizuku / Root）+ 短信回补与实时接收 + 桌面小组件 + 预设取件点 + 后台保活 + 可选 AI 识别 |
| 标准版 `standard` | `com.takegai.fastcode.standard` | 取件码 + 读屏（仅无障碍）+ 可选 AI 识别 |
| 精简版 `lite` | `com.takegai.fastcode.lite` | 只有 16 个入口的快捷跳转；界面用 mochi-compose 实现 |

## 隐私与权限说明

- **默认不联网**：本地 OCR（PP-OCRv4 + Tesseract）在本机完成识别。
- **会用到网络的两处**：
  1. 「检查更新」拉取版本信息（`UpdateAgent`）；
  2. 用户主动切到「AI 识别」并填写自己的接口地址 / API Key 后，点击识别时才会把当前截图发到用户填写的接口。API Key 加密保存在本机。
- **短信 / 读屏**：只在用户主动开启对应功能后工作，解析出的只有码值 / 快递 / 驿站等结构化信息，不上传短信全文，不读取通讯录、位置或身份信息。
- **权限按档位收窄**：精简版不申请短信、无障碍、悬浮窗、前台服务等权限；标准版 / 专业版按需声明，详见各档位 `AndroidManifest.xml`。
- **说明**：以上为默认实现；如你二次修改并接入其他服务，请自行更新免责声明与隐私说明。

## 目录结构

```
app/                    主应用（main 为共用壳，full / shell / pro / standard / lite 为分档源码）
  src/main/             三档共用：首页骨架、设置框架、入口跳转、换肤、更新检查
  src/full/             取件码 / 识屏 / 短信 / 桌面组件等完整功能（standard、pro）
  src/shell/            Shizuku / Root / screencap 等 shell 能力（仅 pro）
  src/pro/              专业版清单（包名、权限）
  src/standard/         标准版清单与兼容空实现
  src/lite/             精简版：Compose + mochi-compose 界面（LiteActivity）
jump-taobao/pdd/jd/     桌面快捷方式直达用的极简跳转小应用
sms-hook/               LSPosed 辅助模块：把新短信转发给专业版（可选安装）
xposed-stub/            Xposed API 编译期桩
libs/                   tesseract4android.jar、shizuku-api.jar
tools/                  识别规则桌面端回归用例、设计令牌生成脚本
docs/screenshots/       README 用界面截图
```

### 主要文件说明

**`app/src/main`（三档共用）**

| 文件 | 作用 |
|---|---|
| `MainActivity.java` | 首页：入口网格、底栏三页、长按拖动排序、首启声明层 |
| `SettingsPanel.java` / `SettingsActivity.java` | 设置面板与设置页：外观、启动页、关于、支持等 |
| `JumpManager.java` | 16 个入口的定义、各平台 URI / 深链方案与逐级降级跳转 |
| `ThemeManager.java` | 主题 / 深色模式 / 每行个数 / 图标 / 壁纸等本地偏好读写 |
| `FlavorConfig.java`、`HomeFeature.java`、`SettingsFeature.java` | 档位开关与功能抽象，main 只依赖抽象，具体实现在 `full` / `lite` |
| `widget/MochiTabBar.java`、`MochiPress.java`、`MochiSpring.java`、`MochiSlider.java`、`UiMotion.java`、`widget/M3Switch.java`、`LiquidSegmented.java` | View 版 mochi / Material 3 风格控件与弹簧动效 |
| `widget/Entry*.java`、`BaseWidgetProvider.java`、`CodesWidget*.java`、`ShortcutSync.java`、`WidgetRefresh.java` | 桌面组件与长按快捷方式，顺序与首页共用同一份偏好 |
| `update/UpdateAgent.java`、`UpdateInstallReceiver.java` | 版本检查、APK 下载与系统安装器安装 |
| `SmsBridgeReceiver.java` | 接收 `sms-hook` 转发的短信广播（详见「已知安全注意点」） |
| `compose/LiquidBottomTabs.kt`、`LiquidBarBridge.kt` 等 | 液态玻璃底栏（Jetpack Compose + kyant backdrop） |

**`app/src/full`（标准版 / 专业版）**

| 文件 / 目录 | 作用 |
|---|---|
| `FullHomeFeature.java`、`FullSettingsFeature.java`、`FeatureFactory.java` | 完整功能装配入口 |
| `code/CodeExtractor.java`、`CodeMeta.java`、`OcrFlow.java` | 取件码提取、快递 / 驿站归属判断与识别流程 |
| `code/PpOcrRec.java`、`TextOcr.java` | PP-OCRv4（ONNX Runtime）与 Tesseract 文本识别 |
| `code/AiOcr.java` | 可选 AI 识别，用户自填接口与 Key |
| `code/CodeStore.java`、`CodeSaver.java`、`AddressBook.java`、`ItemBook.java` | 取件码、预设取件点、物品本等本地数据 |
| `code/BackupManager.java` | 本地导出 / 加密备份 / 恢复 |
| `screen/ScreenHarvest.java`、`HarvestService.java`、`AutoCapture.java`、`ScreenshotShooter.java` | 无障碍读屏取码与前台保活 |
| `screen/SmsReceiver.java`、`SmsWatchService.java`、`SmsBridge.java` | 短信回补、监听与分发 |

**`app/src/shell`（仅专业版）**

| 文件 / 目录 | 作用 |
|---|---|
| `screen/ShizukuShell.java`、`ShellShot.java`、`UiTextDump.java`、`ScreenHost.java`、`CaptureMode.java` | Shizuku / Root 截屏与界面文本读取 |
| `moe/shizuku/server/*.java` | Shizuku 官方 AIDL 生成的接口（Apache-2.0） |

**`app/src/lite`（精简版）**

| 文件 / 目录 | 作用 |
|---|---|
| `LiteActivity.kt` | Compose 入口、mochi 主题、两格底栏、iOS 配色、首启声明层 |
| `LiteEntries.kt` | 入口页、`+` 选择弹窗、一 / 两 / 三列布局与按压动效 |
| `LiteSettings.kt` | 设置首页、外观、关于、支持与赞赏码弹窗 |
| `AndroidManifest.xml`、`FlavorConfig`、`ProbeReceiver.java` | 精简版清单（摘掉多余组件 / 权限）、档位裁剪与调试广播 |

**其他模块**

| 目录 | 作用 |
|---|---|
| `jump-taobao/`、`jump-pdd/`、`jump-jd/` | 独立小应用：点桌面图标直接跳身份码，不经过主界面 |
| `sms-hook/` | LSPosed 模块：hook `SmsProvider.insert`，把新短信用显式广播发给专业版 |
| `xposed-stub/` | Xposed API 编译期桩 |
| `tools/` | `acc_test.py` 解析回归、`deadcode.py` 无用代码扫描、`gen_tokens.py` + `m3_tokens.json` 设计令牌生成、`recog-cases/` 快递归属桌面端用例 |

## 构建

环境：JDK 17、Android SDK（compileSdk 37）、Gradle 由 wrapper 提供。

```bash
# 专业版 release（产物在 app/build/outputs/apk/pro/release/）
./gradlew :app:assembleProRelease
# 标准版 / 精简版
./gradlew :app:assembleStandardRelease
./gradlew :app:assembleLiteRelease
```

Windows 下可直接双击 `build.bat`（需先设置 `JAVA_HOME`），或复制 `keystore.properties.example` 为 `keystore.properties` 并填好自己的发布签名。没有 `keystore.properties` 时会退回本机 debug 签名，仅用于本地编译体验。

精简版界面依赖 `io.github.feice11:mochi-compose` 与 `mochi-icons`（Maven Central）。

## 发布前需要替换的占位

仓库里作者的个人信息已全部替换为占位符，编译前 / 发布前请按需改回自己的：

| 位置 | 内容 |
|---|---|
| `app/src/main/java/com/takegai/fastcode/SettingsPanel.java` | `GROUP_URL` / `COOLAPK_URL` / `GITHUB_URL` |
| `app/src/lite/java/com/takegai/fastcode/LiteSettings.kt` | `GROUP_URL` / `COOLAPK_URL` / `GITHUB_URL` |
| `app/src/main/java/com/takegai/fastcode/update/UpdateAgent.java` | `META_URL`（version.json 直链）/ `PAN_URL`（备用下载页） |
| `app/src/main/res/drawable-nodpi/reward_qr.png`、`reward_alipay.jpg` | 赞赏码占位图，替换成自己的收款码 |
| `app/src/main/res/values/strings.xml` | `splash_author`、`about_author_value` 等作者署名文案 |

`version.json` 示例：

```json
{
  "versionCode": 377,
  "versionName": "3.7.11",
  "apkUrl": "https://github.com/<owner>/<repo>/releases/download/v3.7.11/takegai-pro-v3.7.11.apk",
  "sha256": "<apk 的 sha256>",
  "changelog": ["更新说明"],
  "force": false
}
```

## 已知安全注意点

- `sms-hook` 与主 App 之间通过广播传递短信内容，目前用固定字符串 token 校验（无系统签名权限约束），任何本机应用都可伪造该广播；如对安全性要求高，建议改为自定义 signature 级权限或本地加密校验。
- `Shizuku` 提权能力仅专业版包含，使用时需用户自行在 Shizuku 中授权。

## 赞赏支持

如果这个工具刚好帮到了你，可以请作者喝杯水（完全自愿，不影响任何功能）。

<p>
  <img src="docs/reward/wechat.png" alt="微信赞赏码" width="220">
  &nbsp;&nbsp;&nbsp;
  <img src="docs/reward/alipay.jpg" alt="支付宝赞赏码" width="220">
</p>

## 开源致谢

- Tesseract OCR（Apache-2.0，经 tesseract4android 接入，内含 Leptonica BSD 2-Clause）
- PP-OCRv4 识别模型（PaddleOCR，Apache-2.0）
- Shizuku API（Apache-2.0）
- mochi-compose / mochi-icons（Apache-2.0，精简版界面）
- Kyant backdrop / capsule（Apache-2.0，液态玻璃底栏）
- 跳转链接整理参考：chuhe0719/QuickJump（MIT）、EidenLiu/pickup-code-launcher（MIT）

本项目与任何快递公司、电商平台无隶属或授权关系，相关商标归各自所有者。请遵守所在平台服务条款与当地法律。

## 许可

本项目代码采用 [MIT License](LICENSE) 开源；`libs/`、模型文件与第三方依赖遵循各自许可。
