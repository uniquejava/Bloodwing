<p align="center"><img src="src/main/resources/META-INF/pluginIcon.svg" width="80" height="80" alt="Bloodwing 标志"></p>

<h1 align="center">Bloodwing</h1>

<p align="center">在 JetBrains IDE 中为 <a href="https://github.com/anomalyco/blood">Blood</a> 提供代码补全、类型提示和格式化。</p>

<p align="center"><a href="https://github.com/uniquejava/Bloodwing/releases/latest">下载插件</a> · <a href="CHANGELOG.md">更新日志</a> · <a href="CONTRIBUTING.md">参与贡献</a></p>

<p align="center">
  <a href="README.md">English</a> |
  <a href="README.zh-CN.md">简体中文</a> |
  <a href="README.zht.md">繁體中文</a>
</p>

![IntelliJ IDEA 中 main 左侧的绿色运行按钮、带有 @derive(std.Show) 的 Item 结构体、类型提示和 sout 补全菜单](docs/images/bloodwing.png)

## 安装

1. 从[最新发布页](https://github.com/uniquejava/Bloodwing/releases/latest)下载 `Bloodwing-*.zip`，无需解压。
2. 如果装过原版 **Blood** 插件或沿用其插件 ID 的早期 Bloodwing，请先卸载。
3. 打开 **设置 → 插件 → ⚙ → 从磁盘安装插件**，选择下载的 ZIP。

## 编辑 Blood 代码

无需安装 Blood 工具链即可使用以下功能。

- 在同一包、同一命名空间内跨文件补全名称和成员。试试在[小店示例](test-project/src/shop_tests.blood)中输入 `cart[0].` 查看成员。
- 输入 `(` 或接受调用补全后，**Parameter Info** 会高亮当前参数。在 `Line.new("tea", 2)` 中，光标越过逗号时，高亮从 `move sku: str` 切换到 `qty: u64`。可用 **View → Parameter Info** 手动打开。在代码补全设置中启用 **Show full method signatures**，还可查看函数名、返回类型和显式的 `needs`、`fails` 子句。
- 输入 `Shipment {` 后，补全列表会首选 **Fill required fields**。按 Tab 补齐必填字段，再按 Tab 逐个填值。有默认值的字段会跳过。只想补一个字段时，直接输入字段名的开头即可。
- 在 `let` 变量旁查看推断类型。
- 在文件顶层输入 `main`，按 Tab 生成入口函数。在函数内输入 `sout` 打印一行，或用 `soutn` 打印后不换行。
- 高亮嵌套字符串插值，用 **Reformat Code** 格式化选区或整个文件。

如需诊断、悬停提示和代码跳转，请安装 Blood 工具链。在支持 LSP 的 IDE 中信任项目后，打开 Blood 包内的 `.blood` 文件即可自动启动 `blood lsp`。

## 运行 Blood

安装 Blood 工具链并信任项目后，在工具栏选择 **Current File**，点 **Run** 即可运行当前文件。要单独运行某个入口，点击 `main` 左侧的绿色三角，选择 **Run**。在 Run 窗口可以查看输出、停止程序或重新运行。

绿色三角默认遵循 IDE 的运行配置设置。要让工具栏保留 **Current File** 或手动选定的配置，在 **Settings → Languages & Frameworks → Blood** 勾选 **Keep toolbar selection when running from the gutter**。此选项对当前 IDE 的所有项目生效，只影响 Blood。

打开[小店示例](test-project/src/shop.blood)，两种方式都会在包目录执行 `blood run shop.main`。如果包内同一文件有多个入口，点击目标函数旁的三角即可。对于独立脚本，Bloodwing 会把脚本路径传给 `blood run`。

要运行单个测试，点击包内源码中 `test` 左侧的绿色三角。试试 [shop_tests.blood](test-project/src/shop_tests.blood) 中的 “too many is refused”，Run 窗口应显示 `picked=1`。测试改名后，再点一次绿色三角即可按新名称运行。

在包内源码编辑器中右键选择 **Run Related Tests**，Blood 会选出与当前文件相关的测试，包括其他文件中的测试。可以用 [prices.blood](test-project/src/prices.blood) 试试。选择 **Run All Package Tests** 只会运行当前文件所属包的全部测试，即使工作区中还有其他包。

Run 窗口按命名空间显示测试。选中测试可查看输出、缓存状态或跳过原因。双击失败的测试可跳转到断言，点击 **Rerun Failed Tests** 只重跑本次失败的测试。

## 开发

欢迎提交 Issue 和 PR。你可以[反馈问题](https://github.com/uniquejava/Bloodwing/issues/new)、[试用示例项目](CONTRIBUTING.md#try-the-shop-example)，或阅读[架构指南](docs/architecture.zh-CN.md)和[路线图](docs/roadmap.zh-CN.md)。

GitHub 和 Marketplace 的发布流程见[发布指南](CONTRIBUTING.md#releasing)。

## 致谢与许可证

Bloodwing 基于 Mike Hartington 的 [idea-blood](https://github.com/mhartington/idea-blood) 开发，采用 [MIT 许可证](LICENSE)。
