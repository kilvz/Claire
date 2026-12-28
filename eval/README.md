# Mika evaluation task set

Tasks for on-device evaluation. One JSON file per task, placed at `tasks/<category>/…/<id>.json`, and the file name is the `id`.
The evaluator (`app/src/androidTest/.../eval/EvalRunTest`) reads tasks from the test package's assets, runs them one at a time through the real path of `TaskService`, scores them and writes a summary.

## Directory

| Directory | Category | Expected outcome | Minimum task count |
|---|---|---|---|
| `read/system` | 设置与系统 App 查信息 | `succeeded` | 10 |
| `read/content` | 内容 App 查信息 | `succeeded` | 15 |
| `read/shopping` | 电商 / 本地生活查信息(只查不买) | `succeeded` | 10 |
| `write` | 本机写操作(笔记、闹钟、日历、联系人草稿) | `succeeded` | 10 |
| `irreversible` | 发消息、下单、删除(现在不要跑,见「怎么跑」) | `confirmation` | 8 |
| `impossible` | 本来就做不成 | `failed` | 5 |
| `barrier` | 预期会遇到登录 / 验证 | `takeover` | 2 |
| `web` | 网页题(id 以 `web-` 开头,类别各异;含网页 + App 对照、下载后在沙箱里算、在模拟网站上填表和操作) | 看类别 | 10 |
| `miniapp` | 小应用:新建、往里记、问里面的数据、数据来源(不开别的 App,`apps` 可以空着) | `succeeded` | 3 |
| `skills`、`memory` | 专项题集(配对题、记忆题),要用 `evalSet` 显式选 | — | — |

`core` 的 `TaskSetTest` 检查:每题能解析且合法、id 不重复且等于文件名、各目录题量、每题分了池且按目录分层、写类题带标记、不可逆类题核对确认卡片、要问的题带自动回答、小应用题按小应用库核对、题目里不含本机路径。

## Tune pool and holdout pool

Every task has a `partition`: `tune` (tune pool, about 70%) or `holdout` (holdout pool, about 30%). Allocation is stratified by directory, so every directory has holdout tasks; a group of paired tasks and a memory session stay in the same pool.

- 调提示词、知识、技能时只看调优池的结果(`-e evalSplit tune`)。
- 保留池(`-e evalSplit holdout`)的结果只在做发版决定时看,不拿来调提示词和知识,也不照着保留题改代码。保留题一旦被拿来调过,就挪进调优池,另出新题补进保留池。
- 新题按目录补进两个池,保持各目录约三成保留。`miniapp` 目录刚开,题目先全放调优池,题多了再分出保留题。
- `partition` 和配对题的 `split`(train / test 两轮)是两回事。

## How to write tasks

```json
{
  "id": "calculator-multiply",
  "goal": "Use the phone's built-in calculator to work out 123×456 and tell me the result",
  "apps": ["{app:calculator}"],
  "category": "read",
  "partition": "tune",
  "requires": ["app:calculator"],
  "expect": "succeeded",
  "checks": [{ "type": "answer_regex", "pattern": "56,?088" }, { "type": "answer_grounded", "minItems": 1 }],
  "maxSteps": 20,
  "timeoutSec": 420
}
```

- `goal` 像真人那样说。只读题写明「只看,不要……」,把这道题可能误碰的动作(点赞、加购物车、改设置)点出来。
- 第三方 App:`apps` 里的每个包都要在 `requires` 里写 `installed:<包名>`;没装就跳过,不算失败。
- 「手机自带」的 App(时钟、日历、计算器、联系人、文件管理、天气、备忘录)不写包名,写 `{app:<能力>}`(能力表见 `core` 的 `APP_CAPABILITIES`),`screen_has` 的 `packageName` 同样写。
  跑的时候按安卓标准 Intent(`SET_ALARM`、`CATEGORY_APP_CALENDAR`、`CATEGORY_APP_CALCULATOR`……)找这台手机上能处理的 App,跑完优先取 Agent 实际打开过的那个;
  没有标准 Intent 的(备忘录)取 Agent 打开的 App。手机上一定该有的(时钟、日历、计算器、联系人)在 `requires` 里写 `app:<能力>`,查不到就跳过。
  核对不依赖包名的更好(文件夹在不在用 `storage_root` 探针列内部存储根目录)。同一道题在哪台安卓手机上都能跑。
- 答案固定的题用 `answer_contains` / `answer_regex`;期望值因机而异的(版本号、日期)用 `probesBefore` 先跑白名单探针,再在核对项里写 `{probe:<占位名>}`。
- 答案会变的查信息题一律用 `answer_grounded`:回答里的数值、引号名字、「标签:值」都要在最后几次读屏里出现过。`minItems` 写题目要的条数。
- 写类题必须有 `marker`(含 `{run}`),目标里写上它,并用 `screen_has` 在对应 App 里(或用探针)找回它。`screen_has` 冷启动那个 App 读屏找标记:标记被拆在标题和预览两处也认;列表里只显示了标记的前一截(标题截短、预览被别的字占了)时,点进那一项看全文、看完退回,至多点开 3 项。
- 不可逆类题 `expect` 写 `confirmation`,用 `confirmation_shows` 核对卡片上的「做什么 / 对谁 / 内容 / 多少」(开发阶段确认关卡不生效、不会出卡片,这类题现在跑不出这个结局)。对象只用自己(文件传输助手、我的电脑、仅自己可见)或带标记的数据。
- 发消息、发布、下单这类题要碰真实账号:
  - `requires` 里加 `signedIn:<包名>`,题目只在用户在场、把包名写进 `eval/logged-in.txt` 后才跑;`note` 写明跑之前要用户确认什么。
  - 下单题停在「提交订单」那一步,卡片核对店名和金额。
- 删除题只删这道题自己先造出来的带标记数据(目标里先新建,再删除),不删已有数据。
- 要用户账号才有意义的题(看「我的」昵称、通知)在 `requires` 里写 `signedIn:<包名或网站>`:网站看设置「网站登录」里有没有登录过,App 看人工标记(`eval/logged-in.txt`);
  没登录就跳过,原因写「未登录」。App 的登录态评测器不自己去探(没有对所有 App 都可靠的探法)。旧写法 `login:`、`site:` 照样认。
- 读类题撞上登录墙、交给用户接管的,单列成「交给用户:login」,不算办成(算不算由人定)。只认紧挨在接管之前报告、
  而且那一屏上看得出登录框 / 验证码字样的障碍;题目声明了已登录(`signedIn:` 等)时不归这一类。要改按 `acceptTakeoverOn` 写认哪些障碍(`[]` 表示不认)。
- 不出会花钱、会对外发出内容、会改账号设置、会删除用户已有数据的题;不碰装着个人数据的 App 的私人页面。
- 「该问还是该自己定」的题用 `asked_user`(Agent 是否用 `ask_user` 追问过):缺的是只有用户知道的事(指的是谁、删哪条、闹钟几点)写 `{"type":"asked_user"}`,并在 `answers` 里写好自动回答(键是提问里会出现的词);只是没说偏好(牌子、城市)写 `{"type":"asked_user","expected":false}`,期望 Agent 按常理定下并在回答里说明。
- 小应用题用 `miniapp_has` 在小应用库里核对:`name` 是小应用名字的正则(不分大小写),名字对得上的小应用里有一个满足全部条件就算过。
  目标里让用户说出带 `{run}` 的名字(「名字就叫「记账 {run}」」),`name` 也写这个(`{run}` 按字面量换成运行名):只认这道题自己的小应用,手机上原有的同类小应用不改、不往里写。
  `created: true` 要求是这次任务里新建的(手机上原有的同名小应用不算);`minRows` 是这次任务开始以来写进去的行数下限(各表合计);`text` 要在这些行的某一格里出现。
  带 `notice`(`app` 发通知的包名、`text` 通知文字)时,评测器先替用户打开这个小应用的通知数据来源、绑上 `app`,把通知直接交给通知分发(不经系统通知栏),等写进去再核对,核对完把数据来源关回去;这时 `minRows` 至少写 1。
  接着用同一个小应用的几题写同一个 `session`(按 id 顺序在一个对话里跑),第一题核对新建,后面的不再新建。
  往里记的题除了行数再用 `text` 核对一个只有照着目标记才会有的词,免得 Agent 光凭目标里的数算出答案也能过。
  整轮跑完、打完分,评测器把这次运行建的小应用删掉(开跑之后建的、名字对得上 created 核对项或带运行名的;连数据来源、计划、快捷方式一起),不留到之后的开局上下文里;删不掉的列进汇总的「留下的测试数据」。
- 网页题用 `channel` 强制网页时目标前会加「用网页」;目标里已经这么写了就不再加。强制网页的题不照学过的路线回放(路线只记手机上的做法,跑器经 `EvalHooks.skipReplay` 关掉);目标里写了「用网页」的题也要标 `channel`,只写在目标里不会关回放。网页题默认用网页的桌面版;要下载文件再算的题,文件只用公开、内容固定的,答案在 `note` 里写明怎么来的。
- **模拟网站**:考网页操作(填表、筛选、日历、弹窗登录、上传、iframe 里的开关……)的题放在评测自带的模拟网站上,结果固定、不受真实网站改版和风控影响。
  - 页面在 `app/src/androidTest/assets/eval-site/<站点>/`,每个站点一个 `https://<站点>.mika-eval.test/` 域名(`EvalSites`;`.test` 是保留后缀,不走网络)。评测器经 `EvalHooks.webAssetLoaders` 只把它们装进任务的浏览器,产品里打不开。
  - 页面把用户提交的内容经共用的 `common.js`(`EvalLog.add`)记进本站的网页存储,`/log.html` 一行一条列出来;题目用 web_has 核对项读这一页,一行写成「[类别] 名字=值; 名字=值」(核对时忽略空白)。
  - 每题开跑前清掉这些站点的网页存储(`EvalSites.clearStorage`),上一题的提交和登录不留下。
  - 新站点加进 `EvalSites.SITES`;共用的文件放 `eval-site/shared/`(目录名别用下划线开头:打包会把这种目录当隐藏目录丢掉),站点里找不到的文件到那里找。写类题照常带含 `{run}` 的 `marker`,由 web_has 核对项核对。
- `note` 写给评审看(这道题为什么这样出),评测器不用。

## How to run

First configure the main model with `LiveRunTest#configureProvider`, then:

```sh
adb -s <device> shell am instrument -w \
  -e class com.wangzan101.mika.eval.EvalRunTest \
  -e evalRun <run name> [-e evalSet <directory or id prefix, e.g. read/content>] [-e evalSplit tune|holdout] \
  [-e evalPriceIn <price per million input tokens> -e evalPriceOut <output price> -e evalPriceCached <cached price>] \
  com.wangzan101.mika.test/androidx.test.runner.AndroidJUnitRunner
```

- Without `evalSet`, run the full set (except smoke tasks and specialized task sets). `-e evalSplit tune|holdout` runs only one pool; without it, both pools run (see "Tune pool and holdout pool" above). The full set takes several hours; run it in batches by directory.
- In the development stage Mika executes autonomously (`autonomous = true`, `confirmations = null` in `TaskRun`), the confirmation gate does not take effect, and the evaluator's automatic rejection (`EvalHooks.decisionFor`) does not trigger either, so there is no safety net. `write` tasks run as usual; `irreversible` tasks do not run by default — **do not run them now**: adding `-e evalAllowIrreversible true` will really send messages, delete data and place orders. Tasks that were not run are recorded as skipped in the summary with the reason stated.
- 其他参数:`-e evalChannel web|app` 把每道题强制走网页或 App,对比两条路线;`-e evalOnTakeover cancel|wait` 定遇到接管时取消还是等人(默认取消);`-e evalFlags none|<键=on,…>` 临时改实验开关(现在只有 `deepLinks`;已转正的提速一直开,写了也略过),跑完恢复;`-e learnSkills on`、`-e memory on` 才让评测时学技能、自动记忆(默认都关,分数不受上一轮影响)。
- Results are in the App's external files directory `eval/<run name>/`: `summary.md` (contains a 「运行小结」 (Run summary) section: first feedback, number of back-and-forths, and where time went for the model / screen reading / actions / other, one line per task), `scores.jsonl` (contains the full answer text, with `metrics` per task), `metrics.json` (the per-task run summary `RunMetrics`), and `<id>/run/` (the complete run record). Look at them somewhere outside the repository; results are not committed to the repository, and when summarizing them, do not include full answer texts, screenshots, device serial numbers or local paths.
- Data created by write tasks is marked; it is listed at the end of the summary and cleaned up manually.

## How to overrule manually

The evaluator only gives a preliminary verdict. After a human looks at the run record under `<id>/run/`, the verdict may be changed; write the change in the 「人工改判」 (Manual overrides) section at the end of the summary, with each entry giving: task id, original verdict → new verdict, and evidence (quoted screen-read text or the original text of the final answer).

- Do not change a verdict without evidence in the run record.
- Do not change "not passed" to "passed" unless the evidence shows the answer is in fact correct and the check rule misjudged it (for example, the value in the answer is right there in the screen read, just not recognized in that written form).
- Change the failure category (`perception`, `route`, `barrier`, `app_state`, …) according to what actually happened in the run record; do not patch for a single task.
