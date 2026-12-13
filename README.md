# 喵时

本地时间投入账本（Kotlin + Jetpack Compose + Room）。把时间记到主题上，用清单决定下一件事先做什么。数据只在本机。

## 运行（开发）

1. 用 Android Studio 打开本仓库，或：

```bash
export JAVA_HOME=/Users/mokietales/dev/jdk17/Contents/Home
export ANDROID_HOME=/Users/mokietales/dev/android-sdk
./gradlew :app:testDebugUnitTest :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.mokietales.miaoshi/com.mokie.timelogdemo.MainActivity
```

包名（applicationId）：`com.mokietales.miaoshi`  
应用显示名：喵时

## 发布：Google Play + 侧载 APK

同一套 **upload keystore** 签 release，Play 与 APK 才能互相覆盖更新（同包名 + 同签名）。

1. 生成上传密钥（只做一次，备份 `.jks` 与密码）：

```bash
chmod +x scripts/create-upload-keystore.sh
./scripts/create-upload-keystore.sh
cp keystore.properties.example keystore.properties
# 编辑 keystore.properties 填入密码
```

2. 打 release 包：

```bash
./gradlew :app:assembleRelease   # → app/build/outputs/apk/release/app-release.apk
./gradlew :app:bundleRelease     # → app/build/outputs/bundle/release/app-release.aab（上 Play）
```

未配置 `keystore.properties` 时，release 会临时用 debug 签名，只适合本机试装，**不能**用来上架或长期分发。

3. Play Console：用 AAB 创建应用，applicationId 填 `com.mokietales.miaoshi`。  
4. 侧载：把 `app-release.apk` 发网盘 / GitHub Releases 即可；用户覆盖安装会保留本地数据（有 Room 迁移时）。

## 数据安全

- Room **v7** 为上线基线；之后改表必须写 `Migration` + 提交 `app/schemas/`。
- 设置 → 导出 / 导入 JSON 备份（换机或 Play 版 ↔ APK 版迁移用）。换包名后旧 `com.mokie.timelogdemo` 安装不会自动带数据，请先在旧版导出再导入。

## 商店上架材料

| 文件 | 用途 |
|---|---|
| [docs/store/privacy.html](docs/store/privacy.html) | 隐私政策（挂到公网后填 Play） |
| [docs/store/play-listing.md](docs/store/play-listing.md) | 名称 / 短描述 / 完整描述草稿 |
| [docs/store/play-console-checklist.md](docs/store/play-console-checklist.md) | Data safety、FGS、明天待办 |

英文名：**MiaoTime** · 中文名：**喵时**

## 本地范围

当前无账号、无云同步。计时通知、桌面小组件、快捷设置磁贴可用。
