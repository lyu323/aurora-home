# 极光桌面 · Aurora Home

一个**纯 Java、零第三方依赖、零联网、无后台服务**的 Android 系统桌面（Launcher）。
包名 `net.lyu323.aurorahome`，minSdk 28（Android 9+），固定发布证书可覆盖升级。

## 功能

- **HOME 桌面**：声明 `android.intent.category.HOME`，可在「设置 → 默认应用 → 桌面」里选为系统桌面
- **极光玻璃 UI**：6 套渐变主题、6 套强调色、玻璃透明度 / 圆角 / 暗化 / 模糊实时可调
- **DIY**：相册选壁纸（持久化 URI 权限）、图标大小、主屏列数 3~6、亮/暗文字、动效开关
- **主屏 / Dock / 隐藏应用**：勾选自定义，长按图标可固定到主屏、放 Dock、隐藏、应用信息、卸载
- **应用抽屉**：上滑打开，搜索过滤，图标异步加载 + LruCache 复用
- **时钟卡**：每秒只更新两个 TextView，背景为静态 GradientDrawable，无逐帧重绘
- **系统桌面桥接**：一键设为默认桌面（RoleManager）、临时切回系统桌面、隐私空间/负一屏探测入口

## 系统能力边界

vivo / OriginOS 的「隐私空间 / 原子隐私系统」「负一屏 / 智能生活」是系统桌面与厂商
Framework 的私有绑定，没有公开 Intent 契约，第三方 Launcher 无法接入。本 App 只提供
标准 RoleManager 请求、HOME 选择器与逐项探测的系统入口；探测不到时明确提示，并可用
「临时切回系统桌面」进入这些功能。不伪装实现，不调用隐藏 API。

## 安全边界

- 只读 `PackageManager` 枚举启动器 Activity；卸载 / 默认桌面都交系统标准界面
- 不申请 INTERNET，无 Service / 开机自启 / 工作管理器 / 反射 / shell / root
- 全部 DIY 偏好仅存本机 `SharedPreferences`，不上传
- 构建链 `build.sh` 纯 aapt2 + javac + d8 + apksigner，可本地复现

## 构建

```bash
export ANDROID_HOME=/path/to/android-sdk   # 需 platforms/android-* 与 build-tools/*
bash build.sh
# -> out/AuroraHome-v1.1.0.apk
```

CI（`.github/workflows/build.yml`）在 tag `v*` 或手动触发时构建、校验并发布 Release。
签名密钥为仓库内公开的固定测试密钥（`signing/desktop.jks.b64`），仅用于发布链一致性。

## 许可

MIT
