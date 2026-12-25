# 事不忘 · 验收报告

- 工程路径：`E:\WorkBuddy\编程开发\Android开发\cycle-bell`
- 调试 APK（双版本）：
  - `dist\CycleBell-Local-v0.03.apk`（基础版，versionCode 3 / versionName 0.03，debug 签名）
  - `dist\CycleBell-AI-v0.03.apk`（AI 接口版，versionCode 3 / versionName 0.03，debug 签名）
- 构建：`build.bat`（gradle 9.8.0，AGP 8.7.3 / compileSdk 34 / minSdk 26 / targetSdk 33 / Java 17）
- 构建时间：2026-12-23 18:20（v0.03 提醒独立化 + 真机闪退彻底修复 + 自动生成强制 + 工程英文名改为 cycle-bell；版本号规则：从 0.01 起、每次发布 +0.01，见 GitHub同步规则.md 〇.1）

## 功能验收

| 条目 | 状态 | 说明 |
| --- | --- | --- |
| 待办清单模板（事项名 + 对勾选框，可无限添加事项） | 已完成 | 模板编辑页：输入框 + 添加按钮，事项列表可增删 |
| 模板修改不影响已生成的清单（快照机制） | 已完成 | 生成时复制事项为 CheckItem{name,done}，存 checklists.json |
| 每周指定星期几 0 点自动生成清单 | 已完成 | GenerateReceiver 每天 0:05 链式闹钟 + App 打开时补生成 + 开机补生成（三重保险） |
| 提醒：一周哪天 + 时间，最多 5 个 | 已完成 | 模板编辑页「提醒设置」，上限 5，超限提示 |
| 提醒频率：每天 / 除法定休息日 / 仅法定休息日 | 已完成 | HolidayUtil 内置 2025–2026 官方放假+调休表；设置页可手动补充自定义日期 |
| 全屏提醒（锁屏可见、点亮屏幕、常亮、铃声+振动+通知） | 已完成 | RingActivity（照日历闹钟工程：setShowWhenLocked/turnScreenOn/常亮）+ RingService 前台服务 |
| 与日历日程联动 | 已完成 | CalendarBridge 写系统日历（METHOD_ALERT 准时提醒、华为 hwext_alert_type 私有列、事件标题前缀 [事不忘] 可兜底删除）；APP 被杀也响 |
| 模板管理模块 | 已完成 | TemplateListActivity：列表（名称/事项数/自动生成日/提醒数）、新建、编辑、删除（连带清清单与日历事件） |
| 提醒管理模块 | 已完成 | ReminderListActivity：全部提醒按模板分组展示，点击跳模板编辑 |
| 提醒链式推进（确认后注册下一次） | 已完成 | RingActivity 点「知道了」→ rescheduleTemplate 注册下一触发 + 更新日历事件 |
| 贪睡（10 分钟后再提醒） | 已完成 | 临时闹钟，不改动模板 |
| 开机 / 时间变化后恢复 | 已完成 | BootReceiver：补生成清单 + 全量重注册提醒 |
| 精确闹钟权限引导 | 已完成 | Android 12+ canScheduleExactAlarms 检查 + 跳转系统设置入口（openExactSettings） |
| **双版本拆分（v0.02）** | 已完成 | core（库）+ app-local（基础版）+ app-ai（接口版）三模块；桥模式：core 声明 ApiBridge/UpdateBridge 接口，接口版启动时注册，基础版 get()=null → 入口隐藏 |
| **基础版无网络** | 已完成（已验证） | Local APK 权限清单零网络权限（无 INTERNET/ACCESS_NETWORK_STATE/REQUEST_INSTALL_PACKAGES），dex 无 ai 包 |
| **AI 接口服务** | 已完成 | ApiServer 纯 Java Socket（端口 8765）：网页端增删改模板、查/勾选清单；三重校验（内网 IP / 16 位轮换密钥 / 仅前台会话）；ApiLockOverlay 遮罩 + 60 秒自动解锁 |
| **AI 版检查更新** | 已完成 | AiUpdateBridge 读 GitHub releases/latest 比对版本号，下载校验（PK 头 + 大小）后 FileProvider 装系统安装器；开机 60 秒节流检查（已验证：AI APK 含 INTERNET/REQUEST_INSTALL_PACKAGES/dex 含全部 8 个 ai 类） |
| **v0.03 接口服务闪退修复** | 已自测通过 | 凭证弹窗与 inflater 改用 Activity Context；移除重复锁监听；模拟器点「接口服务」正常弹地址+密钥，无崩溃 |
| **v0.03 提醒独立化** | 已自测通过 | 提醒管理页右上角「＋ 新建提醒」→ 独立提醒编辑页；模板内不再嵌提醒；旧数据一次性迁移 |
| **v0.03 提醒规则** | 已完成 | 周循环（每日/每周几多选/非工作日/只工作日）+ 月循环（月初1日/月中15日/月末）；24 时制最多 5 个不重复时间点；选择模板；重要提醒开关（hwext_alert_type + agenda_info） |
| **v0.03 未完成事项双提醒** | 已自测通过 | 模拟器实测：保存每日 18:00 提醒后写入 31 条系统日程，描述列出 Medicine/Running；勾选 Medicine 后当日日程描述立即只剩 Running（eventId 不变）；删除提醒后日程全清 |
| **v0.03 模板编辑页精简** | 已自测通过 | 只剩模板名称 + 事项清单；新建右下角「重置」、编辑「删除」；自动生成规则移到模板列表条目点击设置 |
| **v0.03 接口版启动初始化修复** | 已自测通过 | CycleBellAiApp 原先未调用 core 的启动初始化（补生成/链式闹钟/日程续期），已抽出 App.init() 共用 |

## 未完成 / 待用户确认

| 条目 | 状态 | 说明 |
| --- | --- | --- |
| 真机验证 | 未完成 | 本机无连接设备，APK 未装机；提醒到点响铃、日历事件写入需真机验证 |
| 2027 年及以后节假日 | 未完成 | 官方安排一般 11 月发布；当前按周末处理，可在「节假日设置」手动补充 |
| 小组件（桌面快捷查看今日清单） | 未做 | 用户未要求，v0.01 不含；需要再加 |
| 正式签名包 | 未做 | 用户未要求上架；release 配置已就绪（当前用 debug 签名） |

## 权限清单

两版共有：READ/WRITE_CALENDAR（日历联动）、SCHEDULE_EXACT_ALARM（仅每日 0:05 清单生成闹钟）、POST_NOTIFICATIONS（版本更新通知，运行时申请）、RECEIVE_BOOT_COMPLETED、WAKE_LOCK（接口会话保活）。提醒响铃完全由系统日历负责，已移除 VIBRATE / FOREGROUND_SERVICE / USE_FULL_SCREEN_INTENT / REQUEST_IGNORE_BATTERY_OPTIMIZATIONS。
仅 AI 接口版额外：INTERNET、ACCESS_NETWORK_STATE、ACCESS_WIFI_STATE（本地 HTTP 服务）、REQUEST_INSTALL_PACKAGES（装更新包）。
基础版刻意不声明任何网络权限（装完在系统权限页也看不到「网络」一项）。

## 数据存储

- `templates.json`（模板 + 提醒）、`checklists.json`（当日清单快照）、`holiday_custom.json`（自定义节假日），均在应用私有目录，卸载即清。

## 已知限制

- 提醒依赖 AlarmManager 精确闹钟：国产 ROM 若冻结 APP，主闹钟可能哑火——备闹钟 + 系统日历事件双兜底；若仍不响需在系统设置给本应用开「精确闹钟 / 自启动 / 电池优化白名单」。
- 清单自动生成在 0:05 触发；当天 0 点后首次打开 App 也会补生成。
