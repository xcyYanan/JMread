# 本地构建

这是 JMread 2.1.0-perf.31 的恢复工程，不是原始 Gradle 工程。仓库包含 Java 改动、编译用接口存根、源码替换补丁和测试；不分发作为构建输入的 APK、完整反编译目录、APK 内的原始资源、工具二进制和签名材料。

## 准备

- Python 3.10+ 与 JDK 21（命令行可用，或设置 `JAVA_HOME`）。
- [Apktool](https://apktool.org/docs/install/) **2.11.1**。补丁对解码后的文件做哈希校验，请使用该版本。
- D8（验证时使用 R8 8.3.37，通过 `--d8-jar` 提供 JAR 文件）。
- Android 14 的 Robolectric 编译接口 JAR：`org.robolectric:android-all:14-robolectric-10818077`。这里不要用精简的 Android SDK `platforms/android-34/android.jar` 替代。
- 自行提供有权使用的 **JMread 2.1.0 原始 APK**。它不是当前的测试版，也不是任选一个第三方 APK。对应 SHA-256 为 `2550557810A7F32761D1536B735D044EFF80F78FF0EF43D4E28643FB456DDC39`。如果没有这份 APK，仍可运行主机测试，但不能从本仓库单独生成 Android 安装包。

## 构建和测试

将本地依赖放在仓库之外，或放在被忽略的 `.local/`。以下是单行命令示例（替换成自己的路径）：

```text
python scripts/build.py --base-apk .local/JMread.apk --apktool .local/apktool-2.11.1.jar --d8-jar .local/r8-8.3.37.jar --android-jar .local/android-all-14.jar
python scripts/test.py
python scripts/verify_release.py
```

构建默认输出 `dist/JMread-unsigned.apk`。构建使用另外的临时目录，不修改输入 APK，也不读取、创建或打包签名文件。若 Windows 上 Apktool 的本地构建工具无法处理用户临时目录路径，可传 `--work-root` 指定无特殊字符的临时目录。需要安装时，用自己的密钥在本地通过 [Android apksigner](https://developer.android.com/tools/apksigner) 签名；不同签名的 APK 不能直接更新既有安装。

`build.py` 首先验证输入 APK，然后应用 `patches/overlay.json` 中的替换操作，再编译 `src/` 并写入次级 DEX。`stubs/` 仅用于编译，不被打包。脚本不会自动下载任何输入。
