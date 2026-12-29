<p align="center"><a href="README.md">English</a> · <strong>简体中文</strong></p>

<p align="center"><img src="src/main/resources/META-INF/pluginIcon.svg" width="80" height="80" alt="Bloodwing 标志"></p>

<h1 align="center">Bloodwing</h1>

<p align="center">为 JetBrains IDE 提供 <a href="https://github.com/anomalyco/blood">Blood</a> 语言支持，适用于 2025.3 及更高版本。</p>

![IntelliJ IDEA 中的 Blood main 函数、购物车商品和总件数的类型提示，以及 sout 和 soutn 补全候选](docs/images/bloodwing.png)

<p align="center"><sub>输入 <code>sout</code> 打印购物车总件数并换行，输入 <code>soutn</code> 则不换行。</sub></p>

## 功能

无需安装 Blood 工具链，即可使用以下功能。

- **代码补全**　补全同一个 Blood 包、同一命名空间内的名称、类型和成员，未打开的源文件也能参与补全，支持链式调用和一键补齐结构体必填字段。还可补全 `std` 路径、`needs` 服务和 `fails` 错误类型。
- **程序入口**　文件中还没有 `main` 函数时，在顶层输入 `main`，按 Enter 或 Tab 生成完整签名，光标会停在函数体内已缩进的空行上。
- **打印语句**　在函数体内输入 `sout`（或 `p`）向标准输出打印一行，`soutn` 省略末尾换行，`serr` 向标准错误打印一行。按 Enter 或 Tab 展开，填好内容后按 Tab 离开。
- **类型提示**　在未标注类型的 `let` 变量旁显示推断类型。可根据字段和显式返回类型推断，例如 `Line.new("tea", 2)?` 的结果提示为 `Line`。
- **语法高亮**　识别嵌套字符串插值，支持代码折叠、注释切换和括号配对。
- **代码格式化**　使用 IDE 自带的 **Reformat Code** 命令格式化选区或整个文件。

补全和提示遵循 `package.blood` 中的 `src` 设置，省略时以包根目录为准。清单中 `unloaded` 排除的文件、工作区内的其他包和依赖包不参与查询。编辑独立文件或 IDE 正在索引时，当前文件内的补全和提示仍可用。

如需诊断、悬停提示和代码跳转，请安装 Blood 工具链。在支持 LSP 的 IDE 中信任项目并打开 Blood 包内的文件，插件会自动启动 `blood lsp`。

## 安装

1. 打开 [GitHub Releases](https://github.com/uniquejava/Bloodwing/releases)，在 **Assets** 下下载 `Bloodwing-<版本号>.zip`，无需解压。标有 **Source code** 的文件是源码包。
2. 在 **设置 → 插件 → ⚙ → 从磁盘安装插件** 中选择下载的 ZIP。如果装过原版 **Blood** 或 **Bloodwing 0.1.1**，请先卸载旧插件。

如果还没有发布版本，可以在项目根目录使用 JDK 21 构建，然后在第 2 步选择 `build/distributions/Bloodwing-0.1.2.zip`。

```sh
./gradlew -Pversion=0.1.2 buildPlugin
```

## 开发

[架构指南](docs/architecture.zh-CN.md) 用小店示例讲解跨文件补全和类型提示的实现，也记录了 RustRover 的插件架构和 Bloodwing 借鉴的设计。

```sh
./gradlew -Pversion=0.1.2 test buildPlugin
./gradlew -Pversion=0.1.2 runIde
```

`runIde` 会在沙盒 IDE 中打开示例项目。可以从[代码补全](test-project/src/shop.blood)和[编辑操作](test-project/src/editing.blood)两个示例开始。
索引完成后只打开 [shop_tests.blood](test-project/src/shop_tests.blood)。在最后一个测试里清空 `Line` 的花括号，选择 **Fill required fields**，应只补入 `sku`。重新输入 `cart[0]` 后的点号，查看 `sku`、`qty`、`status` 和 `total()`。在 `unit_price` 的 `needs` 中补全 `Prices`，再从 `Prices.` 选择 `cents`，确认 `price` 提示为 `u64`。每次试完先撤销，再试下一项。

在 `shop.blood` 里对比 `Line.total` 和 `shop.invoice.units` 中 `qty` 的类型提示。删掉 `Prices.cents(l.sku)` 中的 `.cents`，重新输入点号查看服务签名，按 Tab 接受后应保留原有实参。

## 发布

推送分支和提交 PR 都不会触发构建。要在 GitHub 公开发布未签名的 ZIP，先核对 [CHANGELOG.md](CHANGELOG.md) 中的 **Unreleased**，再给要发布的提交打标签。以发布 `0.1.2` 为例。

```sh
git tag v0.1.2
git push origin v0.1.2
```

推送新的 `v主版本.次版本.修订号` 标签会触发[发布工作流](.github/workflows/release.yml)。工作流测试标签指向的代码，按标签中的版本号打包并检查插件，全部通过后将 ZIP 和 **Unreleased** 中的更新说明发布到 GitHub。此过程不会修改 `gradle.properties`。

如需发布签名版到 JetBrains Marketplace，在 **Actions → Release** 中选择 `main` 分支手动运行。该流程默认只做演练，正式发布时会自行创建版本标签。

[更新日志](CHANGELOG.md) · [反馈问题](https://github.com/uniquejava/Bloodwing/issues)

## 致谢与许可证

Bloodwing 源自 Mike Hartington 的 [idea-blood](https://github.com/mhartington/idea-blood)，现由 [uniquejava](https://github.com/uniquejava) 独立维护。

插件保留了原始 [MIT 许可证和版权声明](LICENSE)。
