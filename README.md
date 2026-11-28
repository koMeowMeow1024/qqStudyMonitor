# qqStudyMonitor

班级 QQ 群里的学习委员。群里帮老师把通知收成作业并跟到截止，私聊里帮同学看自己的进度、讲学习上的问题。

同一个机器人，两条通道。群里是全班共用的班务。私聊只对发消息的那一个人负责；老师、学习委员和同学目前走同一套私聊（查自己的作业、讲题），还没有单独的老师班务私聊。

## 群里

只处理班务，由老师或指定的学习委员账号发布和关闭。交没交不看同学在群里说了什么，只看老师或学习委员发来的已交名册。

**老师或学习委员**

- 发文字或通知截图（可以 @ 机器人）。机器人整理要做什么、截止时间，先回一张确认卡。看不清的时间、地点或事项会追问，不编造截止日期。
- 回复「确认发布」或单独回复「确认」，才把最新一张确认卡写入班务。群成员先全部记为未交。
- 发已交名册：消息里写「名册」「已交名单」「提交名单」「交作业名单」「谁交了」「交齐」或「交作业情况」，文字或截图都可以。机器人抽出已交的人，对照群成员名册改状态。不在这份已交名单上的人保持未交。认不出的名字会点出来，不编造。多项作业同时进行时，名册里要带作业标题。
- 记下的名册会在发布作业后自动再对一次，之后约每 5 分钟重新拉群成员并再对一次，不用同学逐个汇报。
- 「关闭作业」或「关闭班务」。只有一项进行中的作业时直接结束；有多项时写上标题，例如「关闭作业 阅读笔记」。单独回复「关闭」等同于关闭最新一项。关闭后不再催交，也不再出现在未交名单里。

**同学（必须 @ 机器人）**

- 「还没交」或「未交」。按老师名册核对后的结果点名，只显示交没交。
- 「我交了」不会改状态。机器人会说明以老师名册为准。

群成员名册在启动约 15 秒后（仅已配置的班级群）、发布前、以及每次按已交名册核对前，通过 OneBot `get_group_member_list` 同步。同步失败时，只用已经记入名册的人。未监控的群不处理。机器人不回复自己的消息。

一条消息最多带 3 张图。单张或合计超过 `BOT_IMAGE_MAX_BYTES_*` 时，回复图片过大；图读不到时，请对方换一张或补文字。

截止时间会尽量收成 `yyyy-MM-dd HH:mm`。认不出的时间不会拿去催交。进入截止前 `BOT_REMINDER_LEAD_MINUTES` 分钟（默认 30）后，定时任务在群里点名未交的人；超过截止约一天仍未提醒成功的，不再补发。不替老师判断成绩。

## 私聊

私聊同时做两件事，都只对发消息的那一个人。讲题过程、当前讲到哪一步、待答练习不进入群，也不进入别人的私聊。

### 查自己的作业

说「我还没交什么」「未交什么」「缺什么作业」或「还有什么要交」。只查这个人在已监控班级群里、状态仍是未交的作业。配置了多个群时会按群一起列出。

### 讲题

发文字、知识点或题目截图。机器人先指出卡在哪一步，把这一步讲清楚，再留一道同类小题，并且先不给这道小题的答案。课程资料来自本群通知整理出的 `course_material`；资料里没有依据时，直接说「资料里没写清楚」。不代写作业，不编造课程要求。语气按手机短消息来，不用 emoji，也不在 QQ 里画白板。

进度记在 `private_lesson`：当前题目、正在讲的那一步、待答练习。下一句会带上这些，接着处理，不把已经讲过的步骤再讲一遍。最近对话条数由 `BOT_PRIVATE_CONTEXT_MAX_MESSAGES` 限制（默认 12）。

还没讲过题时，下面的短句不会生效，会先请你把题目发来。短句去掉空格后不超过 16 个字才算指令；写进长题目里的同样字样仍按新问题处理。

| 短句 | 也可以说 | 效果 |
| --- | --- | --- |
| 讲细一点 | 讲细一些、再细一点 | 只把当前这一步拆开，不换题 |
| 换种说法 | 换个说法、换种讲法、大白话 | 用大白话重讲当前这一步，不换题 |
| 考我一下 | 考我一道、出一道题 | 只出一道同类小题，不写答案 |

出题之后，短回复（例如 `选B`、`x=3`）会当成这道练习的答案：先判对错，错了只指出错在哪一步。若改问新题（句子较长，或含「怎么」「为什么」「这题」「这道」「不会」），就放下这道练习，重新开讲。

空消息会提示可以发题目、截图，或问「我还没交什么」，以及「讲细一点」「换种说法」「考我一下」。

### 老师私聊

老师或学习委员现在私聊机器人，和同学一样：可以查自己的未交作业，也可以讲题。私聊里发作业通知、确认发布、已交名册或关闭作业都不会生效，这些只在班级群里处理。机器人也不会主动私聊老师。

若以后要分开，只对 `BOT_TEACHER_IDS` 做班务私聊：通知和确认卡、已交名册、「还没交的有谁」都在私聊里完成，确认发布后再写入班级群。只配置了一个班级群时对到该群；多个群时消息里要带群号。同学的讲题短句不进入这条线。这项还没做。

## 技术栈

- Java 21 / Spring Boot 3.5
- LangChain4j + 通义千问。提示词在 `src/main/resources/prompts/`：`class-affairs-system.txt`（作业通知）、`submission-roster-system.txt`（已交名册）、`tutoring-system.txt`（私聊讲题）
- NapCat OneBot v11 WebSocket
- SQLite（作业、进度、课程资料、私聊记录）
- Docker / `docker compose`

## 配置

密钥与连接信息用环境变量，不要提交 `.env`。

| 变量 | 说明 | 默认值 |
| --- | --- | --- |
| `DASHSCOPE_API_KEY` | 百炼 API Key（**必填**） | 无 |
| `DASHSCOPE_MODEL` | 模型 | `qwen3.7-flash` |
| `DASHSCOPE_REPLY_TIMEOUT_SECONDS` | 单次调用超时（秒） | `90` |
| `ONEBOT_WS_URL` | NapCat WebSocket | `ws://127.0.0.1:3001/` |
| `ONEBOT_ACCESS_TOKEN` | NapCat token | 空 |
| `BOT_IMAGE_MAX_BYTES_PER_IMAGE` | 单图上限 | 5 MiB |
| `BOT_IMAGE_MAX_TOTAL_BYTES` | 多图合计上限 | 8 MiB |
| `BOT_PRIVATE_CONTEXT_MAX_MESSAGES` | 私聊带入历史的条数 | `12` |
| `BOT_REMINDER_LEAD_MINUTES` | 截止前多少分钟开始催交 | `30` |
| `BOT_SELF_ID` | 机器人 QQ | `0` |
| `BOT_MONITORED_GROUP_IDS` | 班级群号，逗号分隔 | 空 |
| `BOT_TEACHER_IDS` | 老师 QQ，逗号分隔 | 空 |
| `BOT_COMMITTEE_IDS` | 学习委员 QQ，逗号分隔 | 空 |

`application.yml` 中上述 `bot.*` 项已支持用同名环境变量覆盖（Docker 见 `.env`）。

| 项 | 说明 |
| --- | --- |
| `bot.qq.self-id` | 同 `BOT_SELF_ID` |
| `bot.study.monitored-group-ids` | 同 `BOT_MONITORED_GROUP_IDS`；为空则处理所有群（不建议生产环境留空） |
| `bot.study.teacher-ids` | 同 `BOT_TEACHER_IDS`。在群里可发通知、确认发布、发已交名册、关闭班务 |
| `bot.study.committee-ids` | 同 `BOT_COMMITTEE_IDS`。群里权限与老师相同 |

`monitored-group-ids` 为空时，`isMonitoredGroup` 会放行所有群，仅适合本地调试。

## NapCat

机器人为 **OneBot v11 客户端**，连接 NapCat **正向 WebSocket 服务端**。

1. WebUI → 网络配置 → WebSocket 服务端：`host` 建议 `0.0.0.0`（容器访问用），`port` `3001`，`messagePostFormat` 建议 **`array`**。
2. 若设置 `token`，须与 `ONEBOT_ACCESS_TOKEN` 一致；鉴权头为 `Authorization: Bearer <token>`。
3. 连接成功日志：`已连接 NapCat：ws://...`

常用动作：`message` 事件（群/私聊）、`send_group_msg`、`send_private_msg`、`get_msg`、`get_image`、`get_group_member_list`。

## Docker

与 [DEPLOY.md](DEPLOY.md) 配合使用。

- **本机 NapCat + 容器机器人**：`docker compose up -d --build`，`.env` 中 `ONEBOT_WS_URL=ws://host.docker.internal:3001/`，并填写 `BOT_*` 与 `DASHSCOPE_API_KEY`。
- **服务器 NapCat 与机器人同 compose**：`docker compose --profile server up -d`，`ONEBOT_WS_URL=ws://napcat:3001/`。
- 数据库挂载到 `./data/qq-study-monitor.db`；NapCat 配置与 QQ 数据在 `./napcat/`（见 DEPLOY，勿提交仓库）。

## 运行

```bash
# PowerShell
$env:DASHSCOPE_API_KEY="sk-xxx"
mvn spring-boot:run
```

数据库文件默认 `qq-study-monitor.db`（项目根目录）；Docker 下为挂载卷 `data/qq-study-monitor.db`。

部署见 [DEPLOY.md](DEPLOY.md)。

## 数据库表（概要）

| 表 | 用途 |
| --- | --- |
| `assignment` | 已发布的作业与截止、是否已提醒 |
| `assignment_draft` | 待老师/委员确认的草稿 |
| `assignment_member_status` | 每位同学每项作业的 pending/submitted |
| `group_member` | 群成员名册（和老师的已交名单对照） |
| `teacher_submission_roster` | 老师或学习委员最近一次发来的已交名单 |
| `course_material` | 由群通知整理的资料，供私聊讲题引用 |
| `private_message` | 私聊问答历史（按 user_id 隔离） |
| `private_lesson` | 按 user_id 记住的当前题目、正在讲的步骤、待答练习，以及是否在等答案 |

建表脚本：`src/main/resources/schema.sql`。

## 范围之外

- 不连接教务系统，不自动批改整份作业，不代交作业。私聊只判刚出的那一道练习，并指出错在哪一步。
- 不在群里闲聊；私聊不做通用生活管家，也不生成课表、白板动画或坐标板书。
- 不主动私聊老师。老师在私聊里不能发布班务或提交已交名册。
