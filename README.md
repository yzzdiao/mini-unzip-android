# 迷你解压器 MiniUnzip

一个极简、纯 Java 实现的 Android 压缩包解压器，支持 zip / rar / 7z，视频文件自动解压到系统相册。

界面按 iOS 设置页风格设计（大标题、圆角分组卡片、蓝色主按钮、绿色开关），无广告、无联网、无追踪，所有文件处理均在本机完成。

## 功能

- 支持 **zip / rar / 7z** 三种格式，纯 Java 解压，无需任何 `.so` 原生库
- **视频自动进相册**：按扩展名识别视频（mp4 / mkv / avi / mov / webm / flv / wmv / m4v / ts / rmvb / rm / 3gp / mpg / mpeg），解压到 `/sdcard/DCIM/Camera/` 并触发媒体扫描，相册立即可见
- 其他文件解压到 `/sdcard/Download/DSH-Go/解压输出/<压缩包名>/`
- 支持从系统文件管理器「打开方式」直接传入压缩包并自动解压（`ACTION_VIEW` 文件关联已注册）
- 同名文件自动加 `(1)(2)` 序号，不覆盖已有文件
- 过滤 `..` 路径穿越，防止 Zip Slip
- 顶部/底部全屏适配，无系统 ActionBar、无黑边
- 未捕获异常（含子线程 Error）写入 `/sdcard/Download/DSH-Go/crash.txt`，方便真机排障

## 构建

不需要 Android Studio、Gradle 或完整 Android SDK，只需要 JDK 17、`aapt`、Python 3 和 curl/node（用于下载依赖）。

Ubuntu / Debian 上：

```bash
sudo apt-get update && sudo apt-get install -y openjdk-17-jdk-headless aapt python3 curl
bash scripts/build.sh
```

产物位于 `.build/mini-unzip.apk`，可直接安装到 Android 5.0（API 21）及以上设备。

构建脚本会自动下载全部第三方 jar 到 `.tools/`，编译源码、用 `aapt` 生成二进制 Manifest 与资源表、用 `d8` 生成 `classes.dex`、组装并用 `jarsigner` 签名，最后用 `aapt dump badging` 验证。

> 调试签名使用脚本自动生成的 `debug.keystore`（存于 `.build/`，已被 `.gitignore` 忽略）。**商用发布前请替换为自己的正式签名密钥**，不要使用调试密钥上架。

重新生成应用图标：

```bash
python3 scripts/make_icon.py   # 需要 Pillow
```

## 目录结构

```
.
├── app/
│   ├── AndroidManifest.xml          # 人类可读的清单源码（权限、文件关联、全屏主题）
│   └── res/drawable/ic_launcher.png # 应用图标（1024×1024）
├── src/com/dsh/unzip/MainActivity.java  # 主界面 + 解压引擎（含详细中文注释）
├── scripts/
│   ├── build.sh                     # 独立可复现的一键构建脚本
│   └── make_icon.py                 # 图标生成脚本
├── bootstrap/framework/AndroidManifest.xml # aapt 编译所需的平台 Manifest 模板
├── docs/构建原理.md                  # 无 SDK 构建原理与踩坑记录
├── LICENSE                          # Apache License 2.0
└── NOTICE                           # 第三方依赖归属与许可清单
```

## 版本规则

每次更新时小版本号自动加一：`versionCode` +1，`versionName` 末位 +1（例如 `1.5` → `1.6`）。修改 `app/AndroidManifest.xml` 后必须重新执行 `scripts/build.sh` 并用 `aapt dump badging` 确认版本号。

当前版本：**1.5**（versionCode 6）

## 版权与商用

- 本项目原创代码与图标版权归 **Copyright 2026 yzzdiao (Gatsbyzz)** 所有，采用 **[Apache License 2.0](LICENSE)** 授权。
- Apache 2.0 **允许商用、修改、私有分发、闭源再分发**，无传染性要求；分发时需保留 `LICENSE` 与 `NOTICE`，并保留源码中的版权声明。专利授权条款亦包含在许可证内。
- 所有第三方依赖均为 **Apache 2.0** 或 **0BSD**，全部可商用；完整归属与许可清单见 [NOTICE](NOTICE)。其中 `xz` 使用 0BSD（等效公有领域），`junrar` 与 Apache Commons 系列使用 Apache 2.0。
- 构建工具（R8/D8、aapt）仅参与编译，不打包进 APK；JDK 与 Debian 的 `aapt` 遵循各自许可证。
- 图标由 `scripts/make_icon.py` 用 Pillow 原创绘制，不含第三方美术素材。
- 商用前请：①换成自己的正式签名密钥；②保留 `LICENSE` 和 `NOTICE`（可在应用「关于/开源许可」页面展示）；③确认目标应用市场的隐私与存储权限声明要求（本应用仅申请读写外部存储权限）。

## 已知限制

- 密码保护的压缩包暂不支持
- 分卷压缩包（如 `.part1.rar` / `.z01`）暂不支持
- 为兼容安装时授权，`targetSdkVersion` 固定在 22；通过 `android.max_aspect` 解除 16:9 窗口限制以适配长屏全面屏手机
