# LiuqiuYu v2.4.5

LiuqiuYu 是面向 OriginOS 7 的 LSPosed 模块。

[下载最新正式版](https://github.com/xiao-yu-yi/LiqiuYu/releases/latest) · [v2.4.5 更新内容](docs/releases/v2.4.5.md) · [GPL-3.0](LICENSE)

## v2.4.5 更新（相对 v2.4.3）

- 三套玻璃预设均可选择「应用到全部支持场景」或「仅应用预设外观」。
- 桌面小组件的底板模糊与折射现在跟随预设，和收起的文件夹共用桌面参数。
- 原子岛不可见时停止亮度采样，绘制时不再反复读取设置；实际省电幅度尚未测量。

## 安装

面向 OriginOS 7，需要 root 和支持 libxposed API 101 或更高版本的 LSPosed。安装 APK、在 LSPosed 启用模块并勾选所需作用域后，重启对应宿主或手机。文件夹材质需要勾选系统桌面 `com.bbk.launcher2` 作用域，并在「系统液态玻璃 → 桌面文件夹」开启。

## 从源码构建

使用 JDK 21、Gradle 9.7.1、Android SDK Platform 37.0 和 Build Tools 37.0.0。在仓库根目录执行 `bash build.sh`，签名并校验后的产物是 `build/LiuqiuYu.apk`。自建签名不能覆盖正式版；不要将签名密钥提交到仓库。

## 署名

原作者酷安@Dchigve  
二次开发：小忧鱼