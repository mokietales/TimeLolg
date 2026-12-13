# Play Console 填写草稿 + 明天待办

## Data safety（建议勾选）

| 问题 | 建议答案 |
|---|---|
| 是否收集用户数据 | **否**（应用不收集并上传到开发者） |
| 数据是否加密传输 | 不适用 / 不收集 |
| 用户能否请求删除 | 本机卸载即清除；也可在设置清空前先导出 |
| 是否出售数据 | 否 |
| 是否用于广告 | 否 |

说明：若日后加 Crashlytics / 云同步，必须重填本表并更新隐私政策。

权限相关（本机功能，一般不算「收集」）：
- 通知：显示进行中的计时  
- 前台服务：维持计时通知  

备份 JSON 由用户通过系统文件选择器自行保存，不经过我们的服务器。

## 前台服务 specialUse 声明（英文，可贴 Console）

```
MiaoTime runs a special-use foreground service only while a time-tracking
session is active. The service shows an ongoing notification with pause and
stop actions so the user can control the timer without keeping the app in the
foreground. It does not access location, microphone, camera, or scan other
apps. The service stops when the session ends.
```

Manifest 中已有对应 `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`。

## 内容分级

- 无暴力 / 性内容 / 赌博等 → 问卷选「否」即可，预期 **Everyone / PEGI 3** 一类。

## 目标受众

- 主要：18+（或「无特定年龄段、偏成人效率工具」）  
- 不主打儿童，不参与「专为儿童设计」。

## 隐私政策 URL

1. 把 `docs/store/privacy.html` 挂到可公网访问的地址（GitHub Pages / 个人站均可）。  
2. 将 URL 填入 Play Console → 应用内容 → 隐私政策。

---

## 按顺序做（需你本人的步骤标了「你」）

1. **你 · 上传密钥（只做一次）**  
   终端进仓库根目录：

   ```bash
   ./scripts/create-upload-keystore.sh
   cp keystore.properties.example keystore.properties
   ```

   编辑 `keystore.properties`，把两处 `CHANGE_ME` 换成你刚才设的密码。  
   把 `upload-keystore.jks` + 密码存进密码管理器 / 加密盘。**不要提交 git。丢了就不能更新 Play 应用。**

2. **你 · 打正式包并真机测**

   ```bash
   export JAVA_HOME=/Users/mokietales/dev/jdk17/Contents/Home
   export ANDROID_HOME=/Users/mokietales/dev/android-sdk
   ./gradlew :app:assembleRelease :app:bundleRelease
   adb install -r app/build/outputs/apk/release/app-release.apk
   adb shell am start -n com.mokietales.miaoshi/com.mokie.timelogdemo.MainActivity
   ```

   过一遍：开始/暂停/结束计时、通知、小组件、清单、设置里导出再导入。

3. **你 · Google Play 开发者**  
   https://play.google.com/console → 一次性约 $25 → 创建应用，包名填 `com.mokietales.miaoshi`。

4. **隐私政策 URL**  
   仓库已加 Pages workflow。你在 GitHub：Settings → Pages → Build and deployment → Source 选 **GitHub Actions**（若尚未选）。  
   预期地址：`https://mokietales.github.io/TimeLolg/privacy.html`  
   填进 Console → 应用内容 → 隐私政策。

5. **你 · 商店图 + 文案**  
   真机截图（清单见 `play-listing.md`）。文案从该文件复制。图标暂用现有 launcher。

6. **你 · 上传 AAB 并填表**  
   上传 `app/build/outputs/bundle/release/app-release.aab`。  
   Data safety / FGS / 分级按本文件上半部分勾。

7. **可选**  
   旧包 `com.mokie.timelogdemo` 先导出备份再导入新包。  
   同签名 APK 可挂 GitHub Release 给侧载用户。  
