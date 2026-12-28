# Claire evaluation task set

Tasks for on-device evaluation. One JSON file per task, placed at `tasks/<category>/…/<id>.json`, and the file name is the `id`.
The evaluator (`app/src/androidTest/.../eval/EvalRunTest`) reads tasks from the test package's assets, runs them one at a time through the real path of `TaskService`, scores them and writes a summary.

## Directory

| Directory | Category | Expected outcome | Minimum task count |
|---|---|---|---|
| `read/system` | Settings and system apps information lookup | `succeeded` | 10 |
| `read/content` | Content apps information lookup | `succeeded` | 15 |
| `read/shopping` | E-commerce / local services information lookup (lookup only, no purchase) | `succeeded` | 10 |
| `write` | On-device write operations (notes, alarms, calendar, contacts drafts) | `succeeded` | 10 |
| `irreversible` | Sending messages, placing orders, deleting (do not run for now, see "How to run") | `confirmation` | 8 |
| `impossible` | Cannot be done in the first place | `failed` | 5 |
| `barrier` | Expected to hit login / verification | `takeover` | 2 |
| `web` | Web tasks (ids start with `web-`, categories vary; includes web + app comparison, download then compute in the sandbox, filling forms and operating on simulated websites) | See category | 10 |
| `miniapp` | Mini apps: create new, record into it, ask about the data inside, data source (without opening other apps, `apps` can be left empty) | `succeeded` | 3 |
| `skills`, `memory` | Dedicated task sets (paired tasks, memory tasks), must be explicitly selected with `evalSet` | — | — |

`core`'s `TaskSetTest` checks: every task parses and is valid, ids are unique and equal the file name, task counts per directory, every task is assigned a pool and stratified by directory, write tasks carry a marker, irreversible tasks verify the confirmation card, tasks that need to ask carry an auto answer, mini app tasks are verified against the mini app library, and tasks contain no local machine paths.

## Tune pool and holdout pool

Every task has a `partition`: `tune` (tune pool, about 70%) or `holdout` (holdout pool, about 30%). Allocation is stratified by directory, so every directory has holdout tasks; a group of paired tasks and a memory session stay in the same pool.

- When tuning prompts, knowledge, and skills, look only at tune pool results (`-e evalSplit tune`).
- Holdout pool (`-e evalSplit holdout`) results are only looked at when making release decisions; do not use them to tune prompts and knowledge, and do not change code based on holdout tasks. Once a holdout task has been used for tuning, move it into the tune pool and add new tasks to the holdout pool.
- New tasks are added to both pools by directory, keeping about 30% holdout per directory. The `miniapp` directory is new, so its tasks all go into the tune pool first; once there are more tasks, split out holdout tasks.
- `partition` and the `split` of paired tasks (train / test two rounds) are two different things.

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

- Write `goal` the way a real person would say it. For read-only tasks, state "only look, do not ..." and call out the actions this task might accidentally trigger (liking, adding to cart, changing settings).
- Third-party apps: every package in `apps` must have `installed:<package name>` in `requires`; if not installed, skip it, not counted as a failure.
- For "built-in" apps (clock, calendar, calculator, contacts, file manager, weather, notes), do not write a package name; write `{app:<capability>}` (capability table in `core`'s `APP_CAPABILITIES`), and write the same for `screen_has`'s `packageName`.
  At run time, find the app on this phone that can handle the standard Android Intent (`SET_ALARM`, `CATEGORY_APP_CALENDAR`, `CATEGORY_APP_CALCULATOR`, ...); after the run, prefer the one the Agent actually opened;
  for those without a standard Intent (notes), take the app the Agent opened. For apps that should definitely exist on the phone (clock, calendar, calculator, contacts), write `app:<capability>` in `requires`; if not found, skip.
  Verification that does not depend on package names is better (whether a folder exists is probed with the `storage_root` probe listing the internal storage root directory). The same task can run on any Android phone.
- For tasks with fixed answers use `answer_contains` / `answer_regex`; for expected values that vary by device (version numbers, dates), run whitelisted probes first with `probesBefore`, then write `{probe:<placeholder name>}` in the check items.
- Information lookup tasks whose answers change must always use `answer_grounded`: the numbers, quoted names, and "label: value" in the answer must have appeared in the last few screen readings. `minItems` is the number of items the task requires.
- Write tasks must have a `marker` (containing `{run}`), mention it in the goal, and find it again with `screen_has` in the corresponding app (or with a probe). `screen_has` cold-starts that app and reads the screen to find the marker: it also accepts the marker being split across the title and the preview; when the list only shows the first part of the marker (title truncated, preview taken by other text), tap into that item to see the full text, then go back, opening at most 3 items.
- Irreversible tasks set `expect` to `confirmation` and use `confirmation_shows` to verify the card's "what to do / to whom / content / how much" (during development the confirmation gate is not active and no card appears, so these tasks cannot produce this outcome right now). The target must only be yourself (File Transfer Assistant, My Computer, visible only to me) or marked data.
- Tasks like sending messages, publishing, and placing orders touch real accounts:
  - Add `signedIn:<package name>` to `requires`; the task only runs when the user is present and has written the package name into `eval/logged-in.txt`; `note` states what the user must confirm before running.
  - Order tasks stop at the "submit order" step, and the card verifies the store name and amount.
- Delete tasks only delete marked data that the task itself created first (create it in the goal first, then delete it); do not delete existing data.
- Tasks that only make sense with a user account (viewing the "Me" nickname, notifications) write `signedIn:<package name or website>` in `requires`: for websites, check whether the site is logged in under the settings' "website login"; for apps, check the manual marker (`eval/logged-in.txt`);
  if not logged in, skip, with reason "not logged in". The evaluator does not probe app login state itself (there is no probing method reliable for all apps). The old forms `login:` and `site:` are still recognized.
- Read tasks that hit a login wall and are handed over to the user are listed separately as "handed to user: login" and do not count as done (whether they count is up to a human). Only obstacles reported immediately before the takeover,
  and where that screen shows a login box / verification code text, are recognized; when the task declares it is logged in (`signedIn:` etc.), it does not fall into this category. To change this, use `acceptTakeoverOn` to write which obstacles are recognized (`[]` means none).
- Do not write tasks that cost money, send content externally, change account settings, or delete the user's existing data; do not touch private pages of apps holding personal data.
- For "should ask or decide myself" tasks use `asked_user` (whether the Agent asked a follow-up with `ask_user`): when what's missing is something only the user knows (who it refers to, which item to delete, what time the alarm is), write `{"type":"asked_user"}` and write the auto answer in `answers` (keys are words that will appear in the question); when it's just an unspecified preference (brand, city), write `{"type":"asked_user","expected":false}`, expecting the Agent to decide sensibly and explain in the answer.
- Mini app tasks use `miniapp_has` to verify against the mini app library: `name` is a regex for the mini app name (case-insensitive); if one of the mini apps whose name matches satisfies all conditions, it passes.
   In the goal, have the user say a name containing `{run}` (for example, the user says the name is "Ledger {run}"), and write the same in `name` (`{run}` is replaced literally with the run name): only the mini app belonging to this task counts; existing mini apps of the same kind on the phone are not modified and nothing is written into them.
   `created: true` requires that it was created in this task (an existing mini app with the same name on the phone does not count); `minRows` is the lower bound on the number of rows written since this task started (total across tables); `text` must appear in one of the cells of those rows.
   When `notice` is given (`app` is the package name of the app that sends the notification, `text` is the notification text), the evaluator first opens this mini app's notification data source on the user's behalf, binds `app`, hands the notification directly to notification dispatch (without going through the system notification shade), waits until it has been written in and then checks it, and closes the data source again after checking; in this case `minRows` must be at least 1.
   Then use several tasks on the same mini app to write the same `session` (run in one conversation in id order); the first task checks creation, and the later ones do not create it again.
   For tasks that record into it, besides the row count also use `text` to check for a word that only appears if you record according to the goal, so that the Agent cannot pass merely by computing the answer from the numbers in the goal.
   After the whole round has run and been scored, the evaluator deletes the mini apps created in this run (those created after the run started whose names match a created check item or contain the run name; together with their data sources, schedules and shortcuts), so they do not remain in the starting context of later runs; anything that cannot be deleted is listed in the summary under "leftover test data".
 - For web tasks, when `channel` forces the web, "use the web" is prepended to the goal; if the goal already says so, it is not added again. Tasks that force the web do not replay the learned route (routes only record what was done on the phone; the runner turns this off via `EvalHooks.skipReplay`); tasks whose goal says "use the web" must also be marked with `channel` — writing it only in the goal does not turn off replay. Web tasks use the desktop version of the web page by default; for tasks that need to download a file and then compute, use only public files with fixed content, and state in `note` how the answer was derived.
 - **Simulated websites**: tasks that test web operations (filling forms, filtering, calendars, popup logins, uploads, toggles inside iframes, ...) live on the simulated websites bundled with the evaluation; results are fixed and unaffected by real website redesigns or risk control.
   - Pages live in `app/src/androidTest/assets/eval-site/<site>/`, each site has a `https://<site>.mika-eval.test/` domain (`EvalSites`; `.test` is a reserved suffix and does not go over the network). The evaluator installs them only into the task's browser via `EvalHooks.webAssetLoaders`; they cannot be opened in the product.
   - Pages record what the user submits into the site's web storage via the shared `common.js` (`EvalLog.add`), and `/log.html` lists them one per line; tasks read this page with a web_has check item, where each line is written as "[category] name=value; name=value" (whitespace is ignored when checking).
   - Before each task starts, the web storage of these sites is cleared (`EvalSites.clearStorage`), so submissions and logins from the previous task do not remain.
   - Add new sites to `EvalSites.SITES`; shared files go in `eval-site/shared/` (do not start directory names with an underscore: packaging drops such directories as hidden directories), and files not found in a site are looked up there. Write-type tasks carry a `marker` containing `{run}` as usual, checked by the web_has check item.
- `note` is written for reviewers (why the task is designed this way); the evaluator does not use it.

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
- In the development stage Claire executes autonomously (`autonomous = true`, `confirmations = null` in `TaskRun`), the confirmation gate does not take effect, and the evaluator's automatic rejection (`EvalHooks.decisionFor`) does not trigger either, so there is no safety net. `write` tasks run as usual; `irreversible` tasks do not run by default — **do not run them now**: adding `-e evalAllowIrreversible true` will really send messages, delete data and place orders. Tasks that were not run are recorded as skipped in the summary with the reason stated.
 - Other parameters: `-e evalChannel web|app` forces every task to go through the web or the App, to compare the two routes; `-e evalOnTakeover cancel|wait` decides whether to cancel or wait for a person when a takeover occurs (default: cancel); `-e evalFlags none|<key=on,...>` temporarily changes experiment flags (currently only `deepLinks`; the promoted speed-up is always on and is skipped if written), restored after the run; `-e learnSkills on` and `-e memory on` enable skill learning and automatic memory during evaluation (both off by default, so scores are not affected by the previous round).
- Results are in the App's external files directory `eval/<run name>/`: `summary.md` (contains a "Run summary" section: first feedback, number of back-and-forths, and where time went for the model / screen reading / actions / other, one line per task), `scores.jsonl` (contains the full answer text, with `metrics` per task), `metrics.json` (the per-task run summary `RunMetrics`), and `<id>/run/` (the complete run record). Look at them somewhere outside the repository; results are not committed to the repository, and when summarizing them, do not include full answer texts, screenshots, device serial numbers or local paths.
- Data created by write tasks is marked; it is listed at the end of the summary and cleaned up manually.

## How to overrule manually

 The evaluator only gives a preliminary verdict. After a human looks at the run record under `<id>/run/`, the verdict may be changed; write the change in the "Manual overrides" section at the end of the summary, with each entry giving: task id, original verdict → new verdict, and evidence (quoted screen-read text or the original text of the final answer).

- Do not change a verdict without evidence in the run record.
- Do not change "not passed" to "passed" unless the evidence shows the answer is in fact correct and the check rule misjudged it (for example, the value in the answer is right there in the screen read, just not recognized in that written form).
- Change the failure category (`perception`, `route`, `barrier`, `app_state`, …) according to what actually happened in the run record; do not patch for a single task.
