# 公开发布前检查

1. 已知项目所指的官方客户端是「禁漫天堂」，但尚未核实其公开源码仓库及许可证。发布前应核对实际使用的上游仓库与版本，补齐相应的 `LICENSE`、版权声明和上游来源；若无法核实，不要仅凭 APK 或 GitHub 镜像把它标为「官方开源项目」。本目录目前没有声明开源许可证。[GitHub：为仓库添加许可证](https://docs.github.com/en/repositories/managing-your-repositorys-settings-and-features/customizing-your-repository/licensing-a-repository)
2. 只提交这个目录中的源码、补丁、文档和测试，不提交 APK、密钥、签名产物、依赖工具、本地路径配置、缓存、日志或测试设备数据。`.gitignore` 只是防护，提交前仍需检查 Git 暂存区。
3. 运行 `python scripts/test.py` 和 `python scripts/verify_release.py`。如果已初始化 Git，暂存后再运行 `python scripts/verify_release.py --staged`，并用 `git diff --cached --stat` 和 `git diff --cached --name-only` 审查准备提交的文件。
