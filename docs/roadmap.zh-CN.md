[English](roadmap.md) · 简体中文

# Bloodwing 路线图

<a name="后续候选任务"></a>

## 开发队列

[0.4.0 里程碑](https://github.com/uniquejava/Bloodwing/milestone/1)包含全部八张工单。说“继续下一张票”时，按下表顺序选取第一张仍开放、带有 `ready-for-agent` 标签且没有未解决依赖的工单。顺序只表示优先级，遇到阻塞就往下选。工单状态、依赖关系和验收条件以 GitHub 为准。

| 顺序 | 工单 | 验收场景 |
| --- | --- | --- |
| 1 | [T4 · #29 · 自定义枚举补全](https://github.com/uniquejava/Bloodwing/issues/29) | 在 `Line` 初始化中输入 `status: .`，补全另一文件声明的 `Open` 或 `Paid`。在简单的 `match` 中提示尚未覆盖的变体，保留已有实参。 |
| 2 | [T8 · #33 · 模式绑定变量补全](https://github.com/uniquejava/Bloodwing/issues/33) | 当 `average(classroom)` 返回 `Option<u64>` 时，在 `.Some(mean)` 分支中把 `$me` 补全为 `$mean`，显示类型 `u64`。在 `else` 和块结束后不再提示该变量。 |
| 3 | [T6 · #31 · 注释与多行字符串](https://github.com/uniquejava/Bloodwing/issues/31) | 按 Enter 续写 `///`，切换文档注释时不残留斜杠，输入三个双引号后自动配对并把光标放在块内。 |
| 4 | [T5 · #30 · 文件结构视图](https://github.com/uniquejava/Bloodwing/issues/30) | 无需 LSP 即可浏览类型、函数、服务、层和测试。命名空间分段声明时，仍能分别定位 `shop` 和 `shop.invoice` 中的 `Line`。 |
| 5 | [T7 · #32 · 泛型结构体](https://github.com/uniquejava/Bloodwing/issues/32) | 对 `Parcel<Line>` 这类显式指定类型实参的值，在成员补全、局部类型提示和参数信息中显示具体类型。无法确定的类型保持未知。 |

注释、多行字符串和文件结构视图的设计见[编辑与文件结构](architecture.zh-CN.md#编辑与文件结构)，枚举补全和泛型实参的处理见[自定义枚举与泛型结构体](architecture.zh-CN.md#自定义枚举与泛型结构体)。

## 0.4.0 · 在 IDE 中运行 Blood 测试

| 任务 | 开发者能做什么 | 前置工单 |
| --- | --- | --- |
| [T1 · #26](https://github.com/uniquejava/Bloodwing/issues/26) | 点击行旁图标运行单条测试，查看控制台输出、停止或重新运行。 | 无 |
| [T2 · #27](https://github.com/uniquejava/Bloodwing/issues/27) | 运行与当前文件相关的测试，或运行所属 Blood 包的全部测试。 | #26 |
| [T3 · #28](https://github.com/uniquejava/Bloodwing/issues/28) | 在 IDE 原生测试树中查看结果，跳转到失败的断言，只重跑失败项。 | #26 |

可以用[小店示例](../test-project/src)验收整个流程。先单独运行 “too many is refused”，再打开 [prices.blood](../test-project/src/prices.blood) 运行相关测试。这个文件没有声明测试，Blood 仍能选出其他文件中依赖它的测试。最后在临时副本里改错一处预期总价，运行整包测试，从失败项跳转到断言，修正后只重跑失败项。

[运行流程图](architecture.zh-CN.md#运行程序与测试)标出了测试功能与现有程序运行功能共用的部分。

## 构建策略

日常开发在本地运行 `./gradlew test buildPlugin`。只有推送新的 `vMAJOR.MINOR.PATCH` 版本标签才自动触发 CI。普通提交和 PR 不触发构建，也不设置定时构建。Marketplace 发布保留手动入口，详见[发布指南](../CONTRIBUTING.md#releasing)。
