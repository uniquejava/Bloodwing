<p align="center"><a href="README.md">English</a> · <strong>简体中文</strong></p>

<p align="center"><img src="src/main/resources/META-INF/pluginIcon.svg" width="80" height="80" alt="Bloodwing 标志"></p>

<h1 align="center">Bloodwing</h1>

<p align="center">为 JetBrains IDE 提供 <a href="https://github.com/anomalyco/blood">Blood</a> 语言支持，适用于 2025.3 及更高版本。</p>

![IntelliJ IDEA 中的 Bloodwing 显示语法高亮、推断出的 Map 类型和输入 p 后的补全列表](docs/images/bloodwing.png)

<p align="center"><sub>开发版预览 · 变量类型提示与 <code>p</code> 打印语句补全</sub></p>

## 功能

无需安装 Blood 工具链，即可使用以下功能。

- **代码补全**　根据当前文件补全名称、类型和成员，支持链式调用和一键补齐结构体必填字段。还可补全 `std` 路径、`needs` 服务和 `fails` 错误类型，输入 `p` 可插入打印语句。
- **类型提示**　在未标注类型的 `let` 变量旁显示推断类型。
- **语法高亮**　识别嵌套字符串插值，支持代码折叠、注释切换和括号配对。
- **代码格式化**　使用 IDE 自带的 **Reformat Code** 命令格式化选区或整个文件。

如需诊断、悬停提示和代码跳转，请安装 Blood 工具链。在支持 LSP 的 IDE 中信任项目并打开 Blood 包内的文件，插件会自动启动 `blood lsp`。

## 安装

1. 登录 GitHub，打开 [`main` 分支最近一次成功的 CI 构建](https://github.com/uniquejava/Bloodwing/actions/workflows/ci.yml?query=branch%3Amain+event%3Apush+is%3Asuccess)。
2. 在 **Artifacts** 下下载 `Bloodwing-0.1.2.zip`，无需解压。开发版未经签名，每份构建保留 30 天。
3. 在 **设置 → 插件 → ⚙ → 从磁盘安装插件** 中选择下载的 ZIP。如果装过原版 **Blood** 或 **Bloodwing 0.1.1**，请先卸载旧插件。

也可以在项目根目录使用 JDK 21 从源码构建，然后在第 3 步选择 `build/distributions/` 下的 ZIP。

```sh
./gradlew -Pversion=0.1.2 buildPlugin
```

## 开发

```sh
./gradlew -Pversion=0.1.2 test buildPlugin
./gradlew -Pversion=0.1.2 runIde
```

`runIde` 会在沙盒 IDE 中打开示例项目。可以从[代码补全](test-project/src/shop.blood)和[编辑操作](test-project/src/editing.blood)两个示例开始。

[更新日志](CHANGELOG.md) · [反馈问题](https://github.com/uniquejava/Bloodwing/issues) · [手动发布流程](.github/workflows/release.yml)

## 致谢与许可证

Bloodwing 源自 Mike Hartington 的 [idea-blood](https://github.com/mhartington/idea-blood)，现由 [uniquejava](https://github.com/uniquejava) 独立维护。

插件保留了原始 [MIT 许可证和版权声明](LICENSE)。
