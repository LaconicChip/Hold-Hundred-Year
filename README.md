# 你持有一百年看看

一个人在电脑上就能玩完一轮牛熊的 **A 股模拟炒股游戏**。你带着 10 万本金进场，穿过 11 个纪元——
从券商起舞、杠杆疯牛，到千股跌停、熔断开局，再到抱团瓦解与政策底——看你能不能活到收官日。

<table>
  <tr>
    <td align="center"><img src="frontend/src/assets/img/bull.png" width="150"><br><b>牛小牛</b><br>牛市来了它开门</td>
    <td align="center"><img src="frontend/src/assets/img/panda.png" width="150"><br><b>熊猫滚滚</b><br>熊市来了它陪你蹲</td>
  </tr>
</table>

> 没有账号、没有注册、没有登录。打开就是一张**存档架**：新建一份存档即开一局，旧存档不会被覆盖。
> 行情、事件、消息全部由程序生成，**不构成任何投资建议**。

## 下载就能玩

去 [Releases](https://github.com/LaconicChip/Hold-Hundred-Year/releases) 拿便携包
（`hold-hundred-year-portable-0.2.0.zip`，约 282 MB，Windows x64）：

1. **解压**
2. **双击 `hold-hundred-year.exe`** —— 会自己开一个干净的游戏窗口
3. 关掉那个窗口，游戏就退出，不留后台

包里自带 Java 运行时和浏览器，**不用装 JDK、Node、MySQL，也不用装浏览器**。
存档就是包目录下的 `data\hold_year.mv.db` 一个文件：拷走它是备份，删掉它是清空。

## 一局大概长什么样

第一天你什么都不敢买。第二天指数涨了两个点，你开始后悔。第五天你终于上了车，
并且借了融资——**这时候还是牛市**。

- 每天 90 个行情跳动，从集合竞价走到收盘，中间有午休；**标准模式 72 个交易日约 2 小时，快速模式 36 天约 30 分钟**。
- 行情不是随机数。市场、板块、个股 β 三层驱动，加上波动聚集、肥尾跳跃、日内 U 型和涨跌停磁吸，
  每个纪元都有自己的领涨板块和领跌板块，你能"看出今天是什么行情"。
- 历史名场面一定会发生，只是每局时点不同：**千股涨停、千股跌停、救市、黑 7 月崩盘、妖股三幕、熔断、政策底**。
- 你可以买 24 只虚构股票和 3 只 ETF，也可以打新、融资、甚至碰高利贷。
- 有 8 位营业部的老玩家在同一个榜单上跟你竞争——张大妈追涨杀跌，老王高杠杆，
  跌得狠了他们会"天台排队中"，也可能直接销户。
- 最后要么拿着**通关奖状**离场（看你有没有跑赢百年指数），要么上了**天台**。

<table>
  <tr>
    <td align="center"><img src="frontend/src/assets/img/certificate.png" width="330"><br>坚持到收官日</td>
    <td align="center"><img src="frontend/src/assets/img/rooftop.png" width="330"><br>资不抵债的下场</td>
  </tr>
</table>

## 11 个纪元，一轮完整的牛熊

| # | 纪元 | 你在经历什么 |
|---|---|---|
| 1 | 牛市启动 | 券商集体涨停，权重股抬指数，题材小票还在滞涨 |
| 2 | 杠杆疯牛 | 人人开户，满屏涨停，融资额度悄悄抬高 |
| 3 | 股灾降临 | 连续千股跌停，卖都卖不出去，随后救市与千股涨停 |
| 4 | 二次探底 | 反弹还没捂热又来一刀，国家队托底 |
| 5 | 熔断开局 | 开盘十几分钟全天结束，规则被连夜改掉 |
| 6 | 价值重估 | 外资来了，白酒家电保险被抱团，小票闪崩 |
| 7 | 贸易战熊市 | 关税落地，科技板块领跌，全行业跟着阴跌 |
| 8 | 赛道轮动 | 宁组合接棒，核心资产与锂矿轮流坐庄 |
| 9 | 天量成交 | 算力、半导体、通信成交天量，百元股大爆发，"这次不一样" |
| 10 | 抱团瓦解 | 算力过剩，黑 7 月连崩数日，红利股却创出新高 |
| 11 | 二次探底·政策底 | 十月再崩、ETF 托市，最后等来政策底兑现 |

## 玩法细节（真实 A 股规则，一条不少）

- **交易**：T+1、涨停买不进只能卖、跌停卖不出、ST 半档涨跌停、佣金万 3 起步 5 元、印花税只对卖出收。
- **挂单**：市价立刻成交，限价排队等触价；**盘中挂的单收盘自动作废，收盘后挂的才是隔夜单**，按预测的明日涨跌停校验；午休挂的下午撮合，不算隔夜。
- **停牌与除权**：停牌核查、复牌补跌（妖股出关也可能直接一字涨停）、除权除息与日 K 复权同口径。
- **杠杆**：融资年化 8%，维持担保比例低于 140% 追保、低于 120% 强平（跌停封死就顺延）；
  **高利贷是另一条额度线**，日息按账龄越借越贵，到期强制卖股还债，只进净资产与资不抵债判定。
- **打新**：D+2 / D+4 中签与缴款流程，中一签能改变一局。
- **世界会等你**：没有玩家在线时行情不推进，不会你一回来发现已经收盘三天。

## 和朋友一起玩

- **同一网络**：你启动游戏后，朋友在浏览器打开 `http://<你的内网地址>:8080` 就能进同一张存档架，各开各的存档。
  存档架页面会自动列出这台电脑可用的地址（会滤掉虚拟网卡），点一下就复制；手机也可以直接玩。
  地址可以运行 `game.cmd lan` 打印。连不上时通常是防火墙没放行 8080。
- **不在同一网络**：`cloudflared tunnel --url http://localhost:8080` 可以临时给一个公网地址（带 HTTPS）。
- 存档架没有密码，局域网内谁都能进入或删除任意存档——这是熟人环境下的有意取舍。

## 想改代码 / 自己构建

技术栈：Spring Boot 4 + Java 17 + MyBatis-Plus + MySQL 8 + WebSocket(STOMP)；前端 Vue 3 + Vite + Pinia + ECharts；
不用 Redis 和消息队列，行情状态以内存为权威、MySQL 做 Checkpoint。需要 JDK 17、Node.js、MySQL 8、PowerShell 7。

```powershell
# 建库（开发库与测试库都要，表结构只有 src/main/resources/db/schema.sql 一份权威）
mysql -uroot -p -e "CREATE DATABASE IF NOT EXISTS hold_year DEFAULT CHARACTER SET utf8mb4; CREATE DATABASE IF NOT EXISTS hold_year_test DEFAULT CHARACTER SET utf8mb4;"
mysql -uroot -p hold_year      -e "source src/main/resources/db/schema.sql"
mysql -uroot -p hold_year_test -e "source src/main/resources/db/schema.sql"

.\mvnw.cmd spring-boot:run        # 后端 8080
cd frontend; npm ci; npm run dev  # 前端 5173（自动代理 /api 与 /ws）

.\mvnw.cmd test                   # 后端全量测试（当前 524 项）
.\pack-portable.cmd               # 打便携包，产物在 dist\
```

## 声明

- 代码以 MIT 协议开源，见 [LICENSE](LICENSE)。
- 24 只股票的名称、代码、发行价与人设**全部虚构**，只玩梗，不使用真实股票代码与真实行情数据。
- 吉祥物与 NPC 头像等美术由 AI 图像生成工具产出，仅用于本项目；标题字体站酷快乐体随包内置（OFL 授权），不依赖任何 CDN。
- 本游戏是模拟游戏，旨在让人体会一轮牛熊的节奏，**不构成任何投资建议，也不预测任何真实市场**。
