# LiuqiuYu

LiuqiuYu 是小忧鱼基于开源项目 FucSuperX 二次开发的 OriginOS 7 模块。它关注的是每天都会碰到的小细节。下拉时最先看到的那行日期，调音量时拇指旁的那束高光，还有消息浮现时，卡片背后透出的一点壁纸颜色，都值得慢慢打磨。

每次屏幕亮起，我都希望是你发来的一句「想你了」。

[下载最新正式版](https://github.com/xiao-yu-yi/LiqiuYu/releases/latest) · [v2.1 更新内容](docs/releases/v2.1.md) · [GPL-3.0](LICENSE)

## v2.1 有什么变化？

- **桌面文件夹**：收起的文件夹图标和展开面板接入「清透折射」「音量玻璃」。在「系统液态玻璃 → 桌面文件夹」单独开启，可调模糊和折射强度，两套预设分别记住微调。
- **桌面小组件**：另设开关，为已适配的电量、音乐和闹钟组件处理背景，不改变组件绑定；相册继续使用系统原样。
- **系统面板**：两套预设用于侧边音量、控制中心滑条、消息通知和展开的智慧侧边栏；桌面侧滑返回保留原生动画。通知与控制中心的全屏背景模糊可调至零。

模块还提供原子岛玻璃、通知中心时钟和日期排版。可以在管理器中分享参数码，不必逐项抄滑杆数值。

## 安装与更新

仅面向 OriginOS 7。需要 root 和支持 libxposed API 101 或更高版本的 LSPosed。

1. 从 [GitHub Releases](https://github.com/xiao-yu-yi/LiqiuYu/releases/latest) 下载安装 APK。使用同签名 `io.liuqiuyu.app` 开发版的用户可直接覆盖安装。
2. 在 LSPosed 启用模块，按需勾选作用域，重启相应宿主或手机。
3. 打开模块管理器选择预设。桌面文件夹和桌面小组件默认关闭，按需分别开启。后续可在「关于 → 检查更新」查看正式版说明并下载 APK。

| 功能 | LSPosed 作用域 |
| --- | --- |
| 通知、控制中心、侧边音量 | 系统界面 `com.android.systemui` |
| 原子岛 | `com.vivo.systemuiplugin` |
| 文件夹、小组件 | 系统桌面 `com.bbk.launcher2` |
| 展开的智慧侧边栏 | `com.vivo.upslide` |
| 阻止系统升级检查（可选，与模块自身检查更新无关） | `com.bbk.updater` |

## 从源码构建

使用 JDK 21、Gradle 9.7.1、Android SDK Platform 37.0 和 Build Tools 37.0.0。在仓库根目录执行 `bash build.sh`，签名并校验后的产物是 `build/LiuqiuYu.apk`。自建签名不能覆盖正式版；不要将签名密钥提交到仓库。

## 署名

原作者酷安@Dchigve  
二次开发：小忧鱼
