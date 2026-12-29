[English](roadmap.md) · 简体中文

# Bloodwing 路线图

## 0.4.0 · 在 IDE 中运行 Blood 测试

[0.4.0 里程碑](https://github.com/uniquejava/Bloodwing/milestone/1)跟踪开发进度，验收条件和测试用例见各工单。先完成 #26，随后 #27 和 #28 可以并行推进。

| 任务 | 开发者能做什么 | 前置工单 |
| --- | --- | --- |
| [T1 · #26](https://github.com/uniquejava/Bloodwing/issues/26) | 点击行旁图标运行单条测试，查看控制台输出、停止或重新运行。 | 无 |
| [T2 · #27](https://github.com/uniquejava/Bloodwing/issues/27) | 运行与当前文件相关的测试，或运行所属 Blood 包的全部测试。 | #26 |
| [T3 · #28](https://github.com/uniquejava/Bloodwing/issues/28) | 在 IDE 原生测试树中查看结果，跳转到失败的断言，只重跑失败项。 | #26 |

可以用[小店示例](../test-project/src)验收整个流程。先单独运行 “too many is refused”，再打开 [prices.blood](../test-project/src/prices.blood) 运行相关测试。这个文件没有声明测试，Blood 仍能选出其他文件中依赖它的测试。最后在临时副本里改错一处预期总价，运行整包测试，从失败项跳转到断言，修正后只重跑失败项。

[运行流程图](architecture.zh-CN.md#运行程序与测试)标出了测试功能与现有程序运行功能共用的部分。

## 后续候选任务

下列版本为建议目标。注释、多行字符串和文件结构视图的设计见[编辑与文件结构](architecture.zh-CN.md#编辑与文件结构)，枚举补全和泛型实参的处理见[自定义枚举与泛型结构体](architecture.zh-CN.md#自定义枚举与泛型结构体)。

| 目标版本 | 任务 | 验收场景 |
| --- | --- | --- |
| 0.4.x | T4 · 自定义枚举补全 | 在 `Line` 初始化中输入 `status: .`，补全另一文件声明的 `Open` 或 `Paid`。在简单的 `match` 中提示尚未覆盖的变体，保留已有实参。 |
| 0.4.x | T6 · 注释与多行字符串 | 按 Enter 续写 `///`，切换文档注释时不残留斜杠，输入三个双引号后自动配对并把光标放在块内。 |
| 0.5.0 | T5 · 文件结构视图 | 无需 LSP 即可浏览类型、函数、服务、层和测试。命名空间分段声明时，仍能分别定位 `shop` 和 `shop.invoice` 中的 `Line`。 |
| 0.5.0 | T7 · 泛型结构体 | 对 `Box<Line>` 这类显式指定类型实参的值，在成员补全、局部类型提示和参数信息中显示具体类型。无法确定的类型保持未知。 |

## 构建策略

日常开发在本地运行 `./gradlew test buildPlugin`。只有推送新的 `vMAJOR.MINOR.PATCH` 版本标签才自动触发 CI。普通提交和 PR 不触发构建，也不设置定时构建。Marketplace 发布保留手动入口，详见[发布指南](../CONTRIBUTING.md#releasing)。
