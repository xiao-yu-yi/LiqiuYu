# LiuqiuYu v2.4.3

LiuqiuYu 是面向 OriginOS 7 的 LSPosed 模块。

[下载最新正式版](https://github.com/xiao-yu-yi/LiqiuYu/releases/latest) · [v2.4.3 更新内容](docs/releases/v2.4.3.md) · [GPL-3.0](LICENSE)

## v2.4.3 更新（相对 v2.2）

- 新增「无色水晶」预设：背景零模糊，边缘保留窄幅折射和高光。
- 控制中心 WLAN、响铃／振动和勿扰卡片沿用系统底板，移除重复高光。
- 修复大文件夹首次显示和滑杆、预设切换后材质不刷新的问题；修正旧透明预设只剩描边的问题。
- 升级后请重新点选「无色水晶」，以迁移旧默认值。

## 安装

面向 OriginOS 7，需要 root 和支持 libxposed API 101 或更高版本的 LSPosed。安装 APK、在 LSPosed 启用模块并勾选所需作用域后，重启对应宿主或手机。文件夹材质需要勾选系统桌面 `com.bbk.launcher2` 作用域，并在「系统液态玻璃 → 桌面文件夹」开启。

## 从源码构建

使用 JDK 21、Gradle 9.7.1、Android SDK Platform 37.0 和 Build Tools 37.0.0。在仓库根目录执行 `bash build.sh`，签名并校验后的产物是 `build/LiuqiuYu.apk`。自建签名不能覆盖正式版；不要将签名密钥提交到仓库。

## 署名

原作者酷安@Dchigve  
二次开发：小忧鱼