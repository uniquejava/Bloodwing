[English](architecture.md) · 简体中文

# Bloodwing 的插件架构

这三张图描述 Bloodwing 的目标架构。编辑和文件结构视图读取当前文档，补全和提示还能查询同包声明，运行程序和测试则调用 Blood 工具链。各功能的版本目标和验收场景见[路线图](roadmap.zh-CN.md)。

## 编辑与文件结构

```mermaid
flowchart TD
    Doc["编辑中的文档"] --> Lex["BloodLexer"]
    Lex --> Tokens["光标附近的词元"]
    Tokens --> Comments["续写和切换文档注释"]
    Tokens --> Strings["多行字符串配对与缩进"]
    Lex --> File["BloodAnalysis"]
    File --> Items["命名空间、声明归属与位置"]
    Items --> Outline["文件结构视图"]
    Outline --> Jump["跳转到声明"]
    File --> Decl["补全与提示"]
```

编辑动作只需要判断光标所在的词法环境。例如，在字符串中输入 `///` 应保留原文。文件结构视图需要整份文档的声明、归属和位置。打开[小店源码](../test-project/src/shop.blood)时，两个 `Line` 分别出现在 `shop` 和 `shop.invoice` 下，点击后跳到各自的声明。服务操作和层实现也要按各自的归属显示。索引构建期间或没有 LSP 时，这些操作仍应可用。

## 从点号到候选

在[小店测试](../test-project/src/shop_tests.blood)里输入 `cart[0].`，编辑器应该给出 `sku`、`qty`、`status` 和 `total()`。定义订单行的文件可以一直关着。为什么同名结构体的 `amount` 没有混进来？从这个问题可以看清 Bloodwing 怎样分工。

下图的箭头表示信息流。补全、类型提示和参数信息共享文件分析结果，各自按使用位置查询作用域。

```mermaid
flowchart TD
    Doc["编辑中的文档"] --> A["BloodAnalysis"]
    A --> S["BloodScope"]
    Files["其他源文件"] --> I["BloodDeclarationIndex"]
    P["包的源码规则"] --> Q["siblingDeclarations"]
    I --> Q
    Q --> S
    Std["内置签名"] --> S
    S --> Types["成员与签名，代入已知泛型实参"]
    S --> Variants["期望枚举类型与可用变体"]
    Variants --> C["补全"]
    Variants --> Match["match 分支补全"]
    Types --> C
    Types --> H["类型提示"]
    Types --> PInfo["参数信息"]
```

1. **读当前文本。** [BloodAnalysis](../src/main/kotlin/io/github/uniquejava/bloodwing/lang/analysis/BloodAnalysis.kt) 对编辑器里的文本做词法分析，记录[命名空间区间](../GLOSSARY.md#namespace-section)、声明、所属类型或服务，以及参数和字段。缓存同时检查文档修改标记与来源。它不保存上次补全时的光标和局部变量。
2. **找同包声明。** [BloodDeclarationIndex](../src/main/kotlin/io/github/uniquejava/bloodwing/index/BloodDeclarationIndex.kt) 只根据单个文件的内容，按[命名空间](../GLOSSARY.md#namespace)保存声明摘要。查询时，`siblingDeclarations` 结合[包的源码范围](../src/main/kotlin/io/github/uniquejava/bloodwing/project/BloodPackage.kt)过滤候选，并排除当前文件。因此更改清单时无需把工作区归属写进每个文件的索引。
3. **确定接收者。** [BloodScope](../src/main/kotlin/io/github/uniquejava/bloodwing/lang/resolve/BloodScope.kt) 沿着当前作用域识别出 `cart` 的类型是 `Vec<Line>`，下标访问得到 `Line`。[BloodNamespace](../src/main/kotlin/io/github/uniquejava/bloodwing/lang/resolve/BloodNamespace.kt) 在 `shop` 中解析字段和方法。[订单行定义文件](../test-project/src/shop.blood) 还声明了 `shop.invoice.Line`，其中的 `amount` 属于另一个命名空间。遇到无法唯一确定的声明，插件会放弃依赖该声明的推断。
4. **呈现结果。** [补全入口](../src/main/kotlin/io/github/uniquejava/bloodwing/ide/completion/BloodCompletionContributor.kt) 负责排序、括号和模板插入。[类型提示](../src/main/kotlin/io/github/uniquejava/bloodwing/ide/hints/BloodTypeHintsProvider.kt) 扫描各个绑定，给 `first` 标出 `Line`，给 `label` 标出 `str`。关闭类型提示不影响补全。

在 `Line.new("mug", 2)` 中，[调用分析](../src/main/kotlin/io/github/uniquejava/bloodwing/lang/analysis/BloodCalls.kt) 找到光标所在的调用和实参位置。`BloodScope` 用补全时的作用域和成员列表解析 `Line.new`。[参数信息入口](../src/main/kotlin/io/github/uniquejava/bloodwing/ide/hints/BloodParameterInfoHandler.kt) 把签名和高亮范围交给 IDEA。进入嵌套调用时，弹窗保留外层调用的位置，改为显示内层签名。

三个入口都将当前文件的 `siblingDeclarations` 查询函数传给解析逻辑。解析代码知道自己需要哪个命名空间的声明，索引代码单独处理 IntelliJ 的可用状态。索引构建中、文件不属于可查询的包，或索引在查询期间变得不可用时，当前文件和内置签名仍然可用。

### 自定义枚举与泛型结构体

- **枚举变体。** 声明索引随枚举保存其变体。输入 `status: .` 时，字段类型决定候选来自 `Status` 的 `Open` 和 `Paid`。在 `match l.status` 中，类型来自被匹配的表达式。补全再过滤已完全覆盖的简单分支。带条件的分支可能只覆盖某个变体的部分情况。
- **泛型实参。** 索引保留 `Box<T>` 的原始声明。在使用处明确写出 `Box<Line>` 时，解析层将类型为 `T` 的字段解析为 `Line`。补全、类型提示和参数信息共用这一结果。无法确定的实参保持未知。

## 清单补全

[清单补全](../src/main/kotlin/io/github/uniquejava/bloodwing/ide/completion/BloodManifestCompletion.kt)根据当前文档的括号层级定位字段或列表，再从[清单规则](../src/main/kotlin/io/github/uniquejava/bloodwing/project/BloodManifest.kt)取得可用字段和枚举值。声明索引把符合运行条件的函数另存到 `<main>` 键下，供 `entry` 跨命名空间查询。查询时按当前清单限定同包源码范围。`toolchain` 直接读取 Blood 的本机安装目录，无需启动编译器。

## 按职责找代码

[源码根包](../src/main/kotlin/io/github/uniquejava/bloodwing) 是 `io.github.uniquejava.bloodwing`，其中的 `BloodLanguage` 和 `BloodFileType` 定义语言与文件类型。所有 Kotlin 包属于同一个 Gradle 插件工程。这里的 Kotlin 包和用户项目中的 [Blood 包](../GLOSSARY.md#blood-package) 各有自己的用途。

| 想改什么 | 从这里开始 |
| --- | --- |
| 词法状态、上下文关键字、字符串插值和扁平 PSI | [lang.syntax](../src/main/kotlin/io/github/uniquejava/bloodwing/lang/syntax) |
| 文件里的声明、字段默认值、显式签名 | [lang.analysis](../src/main/kotlin/io/github/uniquejava/bloodwing/lang/analysis) |
| 遮蔽、成员、调用链、局部类型推断 | [lang.resolve](../src/main/kotlin/io/github/uniquejava/bloodwing/lang/resolve) |
| 内置集合方法、泛型替换及常用标准库路径 | [lang.std](../src/main/kotlin/io/github/uniquejava/bloodwing/lang/std) |
| 包和工作区清单、源码筛选和跨文件声明 | [project](../src/main/kotlin/io/github/uniquejava/bloodwing/project) 与 [index](../src/main/kotlin/io/github/uniquejava/bloodwing/index) |
| 补全展示、输入模板、行内提示和参数信息 | [ide.completion](../src/main/kotlin/io/github/uniquejava/bloodwing/ide/completion) 与 [ide.hints](../src/main/kotlin/io/github/uniquejava/bloodwing/ide/hints) |
| 语法配色、新建文件、折叠、格式化和键入行为 | [ide.highlighting](../src/main/kotlin/io/github/uniquejava/bloodwing/ide/highlighting)、[ide.actions](../src/main/kotlin/io/github/uniquejava/bloodwing/ide/actions) 与 [editor](../src/main/kotlin/io/github/uniquejava/bloodwing/editor) |
| 查找可执行文件、启动可选语言服务器 | [toolchain](../src/main/kotlin/io/github/uniquejava/bloodwing/toolchain) 与 [lsp](../src/main/kotlin/io/github/uniquejava/bloodwing/lsp) |
| 行旁运行图标、Current File 和 Blood 运行配置 | [ide.run](../src/main/kotlin/io/github/uniquejava/bloodwing/ide/run) |

### 三条容易混淆的规则

- **工作区与包。** [工作区成员](../GLOSSARY.md#workspace-member)可以共享一个语言服务器。跨文件查询仍然只取同包同命名空间的源码，并应用 `src`、`unloaded`、`batches` 等规则。补全可以读取编辑中的清单，服务器归属使用已保存的工作区清单。
- **[服务](../GLOSSARY.md#service)与[层](../GLOSSARY.md#layer)。** [Prices](../test-project/src/prices.blood) 声明操作，[Prices.Fixed](../test-project/src/fixed_prices.blood) 提供实现。输入 `Prices.` 只出现一次 `cents`。层内的实现不会凭空产生同名顶层函数。
- **私有访问。** 在 Blood 0.0.26 中，同包同命名空间的另一文件可用裸名调用普通私有函数 `item_count`，加上命名空间限定反而会被拒绝。私有关联方法只在声明文件可用。因此索引不能简单丢弃所有私有声明。

上述案例来自 [#13](https://github.com/uniquejava/Bloodwing/issues/13)。修改时可对照[跨文件编辑器测试](../src/test/kotlin/io/github/uniquejava/bloodwing/ide/completion/BloodPackageCompletionTest.kt)和[类型提示测试](../src/test/kotlin/io/github/uniquejava/bloodwing/ide/hints/BloodTypeHintsTest.kt)，再按[小店演示步骤](../README.zh-CN.md#开发)手测。

### 外部工具和插件身份

编辑器行旁的运行图标和工具栏共用 `BloodAnalysis` 识别出的入口。对于包内源码，运行配置在包目录执行 `blood run namespace.main`。对于独立脚本，则在脚本所在目录按路径运行。运行前会检查项目信任状态并查找可执行文件，无需 LSP 支持。

Blood 0.0.26 的语言服务器可提供诊断、悬停和定义跳转。实际初始化响应未声明补全或行内类型提示。只有 [LSP 适配器](../src/main/kotlin/io/github/uniquejava/bloodwing/lsp/BloodLspServerSupportProvider.kt) 依赖 IntelliJ 的 LSP 模块，通过[可选描述文件](../src/main/resources/META-INF/blood-lsp.xml)注册。项目未受信任、找不到工具链或文件不在支持的包里时，不启动语言服务器。

移动实现类时，同步更新[主描述文件](../src/main/resources/META-INF/plugin.xml)和可选描述文件中的类名。保留[插件 ID 和上游不兼容声明](../AGENTS.md#rules-that-are-easy-to-break)，保持索引名和设置标识稳定。[构建脚本](../build.gradle.kts)会将[原始许可证](../README.zh-CN.md#致谢与许可证)放进 JAR 的 `META-INF/LICENSE`。

## 运行程序与测试

运行配置先确定目标。运行程序和测试都要在启动进程前检查项目信任状态并查找 Blood 可执行文件，均无需 LSP。

```mermaid
flowchart TD
    Main["main 行旁图标或 Current File"] --> Run["程序运行配置"]
    One["单条测试"] --> Tests["测试运行配置"]
    Many["相关测试或整包测试"] --> Tests
    Run --> Checks["检查项目信任并查找 Blood"]
    Tests --> Checks
    Checks --> Program["blood run"]
    Checks --> CLI["blood test"]
    Program --> Console["运行控制台"]
    CLI --> Console
    CLI --> Tree["IDE 原生测试树"]
```

插件确定运行目标和工作目录，Blood 负责筛选相关测试，结果可以来自其他文件。测试树根据 CLI 返回的结果标出失败项，并提供源码跳转。

## RustRover 调研

**观察范围**　RustRover 2026.3.2，构建 RR-263.8311.220，macOS arm64。以下来自发行包里的描述文件、JVM 类引用和公开签名。它们能说明模块如何连接，无法据此推断源码工程数量或运行时性能。

从 `RustRover.app/Contents/plugins/intellij-rust/lib/` 开始。主 JAR `intellij-rust.jar` 本身没有 JVM 类，`META-INF/plugin.xml` 的 `content` 声明了 **38 个内容模块**，包含一个补全排序库。

| 发行包中的模块 | 观察到的分工 |
| --- | --- |
| `light.base` | 词法、解析、PSI、Stub 类型、格式化和部分编辑行为 |
| `common` | 依赖 `light.base`，为前后端提供共享表示 |
| `core` | 项目模型、解析、推断、补全、检查和重构。含 7,609 个 JVM 类文件，包括编译器生成的类 |
| `frontend` | 依赖 `common`、`light.base` 和 `light.frontend`，没有直接依赖 `core` |
| `debugger`、`terminal` 等 | 可见独立的调试、终端、覆盖率、性能分析、ML 补全与 MCP 集成 |

查看 `modules/intellij.rustrover.core.jar` 中的 `META-INF/rust-core.xml`，可数出 225 项本地检查、17 项补全贡献器、7 项 Stub 索引、4 项内联提示、3 项参数信息和 2 项运行标记。这些数字统计的是该文件中的注册项。

### 哪些设计值得借鉴

| Rust 插件的线索 | Bloodwing 的取舍 |
| --- | --- |
| `cargo.project` 的 `CargoProjectsService` 和 `lang.core.crate` 的 `CrateGraphService` 分别查询包和编译单元 | 把工作区成员、包源码范围和源码内的命名空间分开处理 |
| `resolve2.CrateDefMap`、`resolve.ImplLookup` 与 `RsNamedElementIndex` 各有职责 | 索引提供候选，解析决定它们在使用处的含义 |
| 补全、类型提示和参数信息都引用 `Ty`。`RsInferenceResult` 可查询表达式类型、已解析的字段和方法 | 共用声明和类型判断，保留各自的界面逻辑。当前只推断有依据的类型 |
| `RsCompletionContributor` 和 `RsDumbAwareCompletionContributor` 分开注册 | 保留本地补全入口，只在索引可用时增加跨文件候选 |
| `lang.core` 下还能看到宏展开、THIR、MIR 和数据流分析 | 现阶段将完整语义诊断交给 Blood 工具链，按实际编辑需求增加本地分析 |

### 后续演进

等[结构视图](roadmap.zh-CN.md#后续候选任务)或重构确实需要稳定的具名 PSI 时，再评估从[文件索引](https://plugins.jetbrains.com/docs/intellij/file-based-indexes.html)迁移到 [Stub 索引](https://plugins.jetbrains.com/docs/intellij/stub-indexes.html)。
