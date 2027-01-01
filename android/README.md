# V力小助手（Android 版）

与 iOS 版 1:1 对齐的安卓版：登录腾讯视频账号、看本月成长值/钻石余额、
逐集购买两部短剧攒成长值。接口细节全部按 iOS 版已实测的规格移植。

## 工程结构

- `app/src/main/java/com/linlang/vli/MainActivity.kt` — 单 Activity 原生 View 界面
  （登录 / 首页 / 买短剧），购买安全规则也在里面。
- `app/src/main/java/com/linlang/vli/ApiClient.kt` — 接口客户端
  （HttpURLConnection，cookie 手动管理）。
- `app/src/main/java/com/linlang/vli/Models.kt` / `JsonHelper.kt` — 数据模型与宽容 JSON 解析。
- `app/src/main/java/com/linlang/vli/Store.kt` — 本机存储。
- `build-apk.yml` — GitHub Actions 构建配置，**手动**放到仓库
  `.github/workflows/build-apk.yml` 后生效（push main 且改动 `android/**` 时触发，
  也可手动 workflow_dispatch）。

技术选型：Kotlin 原生 View，compileSdk 34 / minSdk 26，
网络与 JSON 用系统 API（HttpURLConnection + org.json），
唯一第三方依赖是 ZXing core（生成备用登录二维码）。

## 构建

需要 JDK 17 与 Android SDK（platform 34、build-tools 34）：

```bash
cd android
./gradlew assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

Gradle wrapper 已包含在工程里（gradlew + gradle-wrapper.jar，Gradle 8.7），
GitHub Actions 的 ubuntu runner 上可直接 `./gradlew assembleDebug`。

## 登录状态存哪里

- 登录会话（含 cookie）：用 AndroidKeyStore 里的 AES-256-GCM 密钥加密后，
  存进应用私有的 SharedPreferences（MODE_PRIVATE），相当于 iOS 版的钥匙串；
  没有引入 EncryptedSharedPreferences 依赖。退出登录时清除。
- 设备标识与上次购买汇总：普通 SharedPreferences 私有模式。
- 不经过任何服务器，`allowBackup` 已关闭；换机/清数据后旧会话无法解密，
  会按未登录处理，需要重新登录。

## 与 iOS 版的差异

- 授权确认页在**系统浏览器**打开（iOS 是应用内 Safari 页），确认后切回本应用，
  轮询在后台继续，每 2 秒查一次状态。
- 首页没有下拉刷新，用「续期并刷新数据」按钮。
- 其余功能与安全规则一致：跳过已拥有、连续失败 3 次停、单集扣费 >1 钻停、
  累计超上限停、余额读不到停、每买 10 集核对成长值没涨停、停止在集间生效。

By 琳琅

