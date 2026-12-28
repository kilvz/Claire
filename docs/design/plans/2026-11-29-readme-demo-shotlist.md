#README and promotional material shooting list

Date: 2026-11-29 · Corresponding draft: `docs/design/prototypes/readme-draft/README.zh-CN.md` (the gray dotted box in the preview page, the number is consistent with this article; the draft puts one main case in each category, and the alternative case is written "can also be said")

## Criteria for selecting cases

Each case has at least three items: **unique** (other mobile agents can’t do it or can’t do it well), **understandable at a glance** (you can understand what it is doing within 3 seconds), **with a sense of life** (ordinary people will encounter it every week), **good-looking** (with contrast, movement, and a clear result at the end). Hard conditions: **It can be reproduced stably**, and only those who shoot it ten times will be used.

Things not to be photographed: Adding shopping carts, checking flights, reading news lists, and other things that everyone does; looking at advertisements to get memberships, and saying hello in batches, etc., can easily be said to be unfair or illegal.

## Uniform specification (all materials should follow this)

| Item | Requirements |
|---|---|
| Device | The same Android 14+ phone (required for S4), new interface, light mode |
| Screen | The same clean light-colored wallpaper; the status bar time and battery are fixed, the signal is full, and the notifications are cleared; the system language is consistent with the README language |
| Account | Dedicated demo account: chat records, orders, and contacts are all clean demo content, and no coding is required when shooting |
| Narrative | The first line of subtitles writes the user’s original words → Process (can be accelerated) → The result is frozen for about 1 second |
| Honesty | Speed up and mark "2×" and "4×"; cut and wait and mark "edited and waiting" in the corner; do not take staged shots or synthesize false results |
| For README | GIF (GIF or dynamic WebP, try WebP first, it will be much clearer); first screen width 640, ≤3 MB; six frames 9:16, width 360, each segment ≤12 seconds, ≤2 MB; small animation 1:1, 2–3 second loop, ≤800 KB |
| For social platform use | The same material is exported to MP4 (1080×1920 vertical screen / 1920×1080 horizontal screen), with subtitles |
| Two sets of languages | The Chinese version uses domestic App, and the English version uses overseas App, which is consistent with the division method of the case library (`app/src/main/assets/chat/empty_ideas.json`) in the App |
| File | Put `docs/media/` into the film and name it `readme-<number>-<language>.<suffix>`, such as `readme-s1-zh.webp` |

## 1. First screen main demonstration

### First screen introduction film (Defined on 2026-11-30, has been put into draft)

- **Why change**: H The original screen recording looks rough when shown on the first screen, and it only talks about one thing. The first screen was changed to a dynamic design film made by myself, and H was moved to "operate any app" as an example.
- **Method**: `docs/design/prototypes/readme-draft/hero/hero.html` is a web animation, `render(t)` draws each frame according to time; use headless Chrome to take screenshots frame by frame (the script is in the session draft area, CDP adjusts `render` and then takes screenshots), ffmpeg synthesizes mp4, and img2webp compresses it into an animated picture. The real machine footage is re-edited from the original screen recording without double-speed corner markers, split into frame-by-frame jpg and placed on `hero/real/` (video in headless Chrome cannot capture new images).
- **Finished film**: Horizontal screen 1280×720, 26 seconds loop; the full version with the title on the first screen of README (`docs/media/readme/hero.webp`, 26 seconds, 960 width, 15 fps, 1.7 MB; the version without the title `?nointro=1` is too abrupt at the beginning and has been abandoned; when taking frame-by-frame screenshots, the URL must contain `?capture=1`, otherwise the page will automatically play and cover the screen); `hero/hero.mp4` It is the full version with the title (26 seconds, 2.3 MB), reserved for Bilibili and X.
- **Storyboard**: Nebula opening "AI assistant living in your mobile phone" → Drawn explanation (01 Say "Compare three nearby milk teas and make a table" → 02 You swipe your phone as usual, search for stores on the green frame background screen, and select each house → 03 The result table returns to the conversation and asks if you want to place an order) → Real device screen recording "Online surfing, operating apps, calculating accounts and drawings are all a matter of one sentence" (W1, A1, F1 Three units side by side) → Eight items in the ability ring "One sentence, leave it to Claire" → Ending slogan and label.
- **Constraints**: No third-party brands appear in the picture (takeaway apps, store names, and prices are all fictitious and generic); only draw what it can really do.

### H · Let it do things while watching TV shows (changed to an example of "operating any app")

- **What to talk about**: "Doesn't take up your screen." This is a picture that is unique to Claire and cannot be captured by others.
- **Screen**: Play the video in full screen on the home screen (or browse the Little Red Book), and people keep watching it; say "order a takeaway from the last restaurant" to the Claire capsule; a real-time small screen of Claire appears in the corner, open the takeout app in the background, select it, and stop before payment; the video does not stop during the whole process; finally, "It's done, waiting for you to confirm the payment" pops up.
- **Preparation**: Meituan Waimai has been logged in and has a historical order and delivery address; inquiry mode (will stop before payment).
- **Specifications**: Horizontal screen 16:9 synthesis (the phone is centered, and both sides are blank for subtitles), or vertical screen original painting; 12–15 seconds, process 4×.
- **English version**: Uber Eats focuses on the last order.
- **Captured and put into draft** (takes/h, 31.1 seconds, working part 16×; animation width 360, 2.6 MB, MP4 width 540): The vertical screen video of station B is played in full screen, click the capsule "typing" → New conversation → "Order a takeaway from the last place on Meituan", about 2.5 After a few minutes, it stopped at "I want your consent: place an order" (¥30.9), and then I clicked "Disagree". The store branch name has been coded; the 20 seconds that people wait in the air before sending are cut off. The real-time small picture is in the capsule panel (middle of the screen), not in the corner. The front desk is the video and barrage of Station B's "China National Geographic". There are copyright concerns and will be decided before implementation.

## Two and eight categories of capabilities, one main case for each category

The README doesn’t just talk about “operating the App”. It is divided into eight categories according to ability. Each category has a main case to make an animation, and there are also alternatives. If there are too many animations, the page will be heavy. Each paragraph should be limited to 1.5 MB.

| Category | Number | Main case (user's original words) | Screen focus | To log in / To prepare |
|---|---|---|---|---|
| Operation App | A1 | ~~"Order a cup of milk tea, play a song, and check the express delivery" three things to do at the same time~~ | No more filming (2026-11-30), the draft space will be changed to A2 | — |
| | A2 | Look at the list of coffee shops in Xiaohongshu, order capsules and "ask this screen": "Collect the first three in Dianping" | Bring up the current screen and do it across apps in the background | Dianping has logged in. Captured and put into the draft "Operate any App" (takes/a1, 34.4 seconds, 20× during the working period): Xiaohongshu searched for the list of popular coffee shops at the top of "Shenzhen Coffee Shop", and collected three of them in about 2 minutes and 50 seconds. At the end, I turned to it to explain how to choose a branch or a store with the same name. Switch to using a capsule instead of setting a default digital assistant; cut out two periods of waiting time |
A3
| Go online | W1 | "Go online to compare the price, battery and screen of iPhone 17 Pro and Xiaomi 17 Pro, make a form and send it to me" | Browse the web page in the background browser → pop up the form in the conversation | No need to log in to the web page. Already taken (takes/w1, 22.7 seconds, completed in about 3 minutes and 40 seconds, waiting at 12–40×), pending confirmation. How to shoot: Expand the task card, click on the small screen to enlarge the web page, and finally slide the table horizontally to reveal the second column. The original "Price comparison and negative reviews of three sweeping robots" only completed 2/5 in 8 minutes and was abandoned |
| | W2 | "Look at the newly opened issues in my GitHub repository this week, pick out the bugs and sort them" | Use the website you have logged in to do the work | Log in to GitHub in the Claire "browser" (alternative B site "see later") |
| File and calculation | F1 | Send a bill: "Look at where the money was spent last month and draw a picture" | Sandbox Python → Return a picture and conclusion | Demo bill CSV (demo data, indicated on the screen). Shot (takes/f1, 17 seconds, waiting position 30×), pending confirmation. The problem of not displaying the picture in the front-end reply has been fixed (DeskExchange adds the picture/workspace reference, and reads it according to the subtask workspace of the report source) |
| | F2 | "Find this month's receipt photos in the album, combine them into a PDF and send them to me" | Read Album → Sandbox Synthesis → File Card | Album Pictures/MikaDemo has placed 4 demo receipts (printed "demo data·non-real receipts"). Already taken (takes/f2, 17.7 seconds, completed in about 70 seconds, waiting area 16×), confirmed, in the draft and F1 in the same column as "File and Calculation": #971 No longer open the gallery after adding copy_media_to_workspace; click the file card at the end to flip through the 4-page PDF. Two previous test shots (lack of import tools, 6 minutes of random clicks in the gallery) Abandoned |
| Generate | G1 | Send a photo: "Change the background to the seaside" | Original image → New image | Image model (OpenAI or Gemini) |
| | G2 | "Use this photo to make a 5-second video" | Make the picture move | Video model (Volcano Ark Seedance) |
| Telephone and Voice | V1 | When the courier calls, Claire will answer it for you → Summary + WeChat follow-up draft | Real-time subtitles come and go | Real-time voice service (OpenAI Realtime or Doubao); friends call from another mobile phone; verify first #870 |
| | V2 | "Call Master Wang and ask what time he can come to repair the air conditioner tomorrow" | Claire dials, talks, hangs up, reports | Same as above; use a friend's number |
| | V3 | Make a voice call with Claire while walking | Used for promotional video, README can be left alone | Same as above |
| Mobile phone data | D1 | "Tomorrow afternoon the meeting will be changed to 4 o'clock, text message to inform participants" | No need to open the app, it will be done in a few seconds; I will ask you before sending a text message | Authorize all with one click; Demonstrate the meeting and contacts, use another card of yours or a friend's number |
| | D2 | "Which app have I used the most this week?" | Read the usage time and get the ranking in seconds | Authorize all with one click |
| Automation | T1 | "Have done the check-in for Taobao, JD.com, and Alipay, and do it automatically at 8 o'clock every day from now on" | Tick each item → a scheduled task will appear | Taobao (logged in), JD.com, and Alipay; only take pictures of sign-ins and not ads |
| | T2 | "Tell me if the price of this item drops by more than 50 yuan" | Conditional task card + preview next execution | Taobao |
| Call it anytime, anywhere | R1 | When you are outside, post in WeChat "Look at how many stars Claire is on GitHub now, and send me a screenshot" | Receive text and screenshots on WeChat | Settings › WeChat scan QR code to bind; avoid typing into WeChat (#749). Already photographed and put into draft (takes/r1, 27.5 seconds, waiting time 36×/22×): Changed to a system that does not require logging in. "Look at how many stars the wangzan101/Claire warehouse currently has on GitHub, and send me a screenshot." (JD.com orders need to code the receipt information). WeChat is installed on the test machine. It takes about 2 minutes to reply with text and screenshots. At the end, click on the screenshot. Flaw: The "Background webpage is running" capsule blocks half a line of replies and the right side of the enlarged screenshot; the screenshot is a desktop version of the webpage, and the file list is still loading |
| | R2 | The AI ​​assistant (Claude Code / Codex) on the computer lets the mobile phone do things in one sentence | Terminal on the left, mobile phone screen on the right | Claire's Skill or CLI is installed on the computer, and the mobile phone is connected via USB. Captured and put into draft (takes/r2, 33 seconds, horizontal screen 1080p, waiting area 3–4×): In the desktop version of Claude, he said "Ask Claire on the mobile phone to go to Autohome to check the top three SUV sales this month", dispatched by companions/mika's CLI; on the mobile phone, open the sidebar "Backstage Screen › View Screen" to zoom in, and press left and right to align the recording start time. Only recording the home screen of the mobile phone will result in a static home page (the task is running on the background screen), so this is the first time to reshoot |

No login required and can be taken at any time: W1, F1, F2, D2, L1, L2, R2.

## 3. Small animated pictures

| Number | Screen | Preparation | Status |
|---|---|---|---|
| L1 | Click on an app with an open-screen advertisement, and the ad will be skipped as soon as it flashes | Turn on "Automatically skip open-screen ads" in the settings | Autohome photographed: The ad will be skipped after appearing for about 0.4 seconds (the log confirms that it was Claire who jumped it), pending confirmation. Baidu deprecated: Information flow thumbnails should not be displayed, and open-screen ads are unstable |
| L2 | Received a message that is difficult to reply → Click on the capsule "Ask this screen" → "How to reply to this" → Two or three reply suggestions | Suspension capsule is on; model that can see pictures | Photographed and put into draft (takes/l2, 22 seconds, waiting area 12×): Another mobile phone sends a real text message "Are you coming to the Sunday party? Do you want me to pick you up on the way?" The number is coded in three places. The first two times, Claire mistook the grayed-out send button (named "Unable to Send") as the phone's inability to send text messages, which has been fixed (user_screen.detail prompt: the control name is just a label) |
| L3 | "Teach Claire" → Demonstrate once → Generate a skill card | Choose a simple process of three to four steps | Captured and put into draft (takes/l3, 21.8 seconds): Teach "Look at this month's SUV sales rankings in Autohome", three steps (open, sales rankings, SUV). When you start the demonstration, you will return to the desktop. The desktop weather component is exposed and has been cut off. The compiled skills mistakenly say "roll multiple times in the demonstration", but they actually don't roll |
| L4 | "I will order coffee with less ice in the future" → There is one more entry in the memory page | None | Photographed and put into draft (takes/l4, 16.7 seconds). For the first time, the front desk directly replied to "Remember" but it was not saved. It has been repaired (front desk prompt: remember that tasks must be assigned for requests) |

Specifications: 1:1 or portrait, 2–3 second loop, original speed or 2×.

## 4. Other materials

| Materials | Where to use | Description |
|---|---|---|
| **Warehouse Sharing Card** (Social preview) | The picture displayed when the link is posted to X, WeChat, or group | 1280×640. The warehouse is not currently set up, and the image automatically generated by GitHub is used. Use the Nebula image to add the slogan "AI assistant that lives in your phone." The lowest cost and the greatest exposure, do it first. Already done: `readme-draft/social-card.png` (source file social-card.html, exported at 1280×640 for headless Chrome). Nebula redraws it according to the appearance of the App homepage, using universal icons for eight types of capabilities, and does not include other App icons; wait until the warehouse Settings › Social preview upload |
| E · "You can call it anywhere" diagram | Promotional video, Xiaohongshu graphics and text (this section of README uses R1 and R2 screen recording instead) | The mobile phone is in the center, and the six entrances of the conversation page, capsule, power button, WeChat Feishu, phone, and computer are arranged in a circle, following the Nebula style of painting; made into SVG, with one version in dark and light colors |
| 30–60 seconds promotional video | X, B station, video account | Can be lengthened on the first screen introduction video (hero.html). Original plan: Nebula opening → H to watch dramas → V1 to answer the phone → W1 to publish the web page → G1 to change the picture → R1 to distribute work on WeChat → ending slogan and download address |
| Pictures and texts of 9 pictures | Little Red Book | One cover (nebula + slogan), and each of the other pictures has a scene: large font title + mobile phone screenshot |

## 5. Sequence

1. Share cards and diagrams: No need to take pictures, do them first.
2. Shoot first without logging in: W1, F1, F2, D2, L1, L2, R2.
3. Log in to the app and website and take pictures: H, A1, A2, T1, T2, W2, R1.
4. If you want friends to cooperate or match the model: V1, V2, D1, G1, G2.
5. The Chinese version is all finished, and then the English version will be shot.
6. After all the materials are available, replace the placeholders in the draft and then implement the README.

### Screenshots instead of screen recordings (Defined on 2026-11-30, already put into draft)

Instead of recording videos in the three grids of generating pictures, making calls, and automating, use real machine screenshots instead (full screen, frameless, same size ratio as screen recordings in other grids, 540 wide webp, in `takes/`):

- **G1 generates images**: `g1a` (says "Make a poster for the weekend book club...", it asks about the location while doing it) + `g1b` (produces a poster, attaches PNG and A4 PDF). The test machine is not equipped with a drawing model, so I took the poster as an example; "Change the background to the seaside" and move it to "You can also say".
- **V1 making and receiving calls**: `v1a` (receiving page: automatic answering standby, rules, opening remarks) + `v1b` (dial page: filling in number and things to be done). The record page has a real number, but it is useless; the call record is not intercepted when expanded.
- **T1 Automation**: `t1` ("Check Claire's newly opened issues on GitHub at 8 a.m. every day..." → Scheduled tasks run at 08:00 every day). The sign-in sentence was moved to "You can also say"; the repeated issue examples in the "Online" column were replaced by searching for headphone reviews.

### Typesetting adjustment (2026-11-30)

- Abilities are divided into two levels: operating apps, surfing the Internet, files and calculations are kept in large rows (the pictures are uniformly 150 wide, and the two pictures are side by side); generating, making and receiving calls, mobile phone data, and automation are changed into four small cards in a row (each one is a picture, 180 wide), and their "can also be said" are combined into a list.
- `w1` `f1` `f2` `d2` The four animations cut out the empty home page at the beginning, starting from the frame when the message bubble appears (from 2.0 / 6.0 / 2.5 / 3.5 seconds respectively, 10 fps heavy pressing).
- "Why Claire" was moved below the first screen video and changed to a row of five boxes.
- "You can call it anywhere" The two demos are divided into widths according to height (vertical screen 180, horizontal screen 700). The following table only contains the things that are not in the demo: floating capsule, long press the power button, and phone.
- The second half: If the mobile phone requires a sentence, the detailed table will be folded; the structural diagram will be folded. The full page dropped from about 9100 pixels to about 7000.

### Scope of entering the warehouse (2026-11-30)

- The materials actually used in the draft and README are included in main: webp, `hero/hero.webp`, `hero/hero.mp4`, `hero/hero.html`, and sharing cards used in `README.zh-CN.md` and `takes/`. The pictures and links in the draft are changed to the directory where the draft is located. You can directly open the draft on GitHub to see the effect.
- Not in the warehouse: `hero/real/` (real machine footage and frame-by-frame jpg, more than 60 MB), original screen recording, old placeholder svg, local preview page. To re-render the first screen clip, first re-export `hero/real/` from the original screen recording according to the editing parameters above.
- The official replacement of the Chinese README must be changed together with the English `README.md` and the translations in each language: `ReadmeTranslationsTest` requires that the number of `##` sections and local images in the translation be consistent with the English version.

### Official replacement (2026-11-30)

- The draft has been implemented: `docs/readme/README.zh-CN.md` has been replaced with a new version, the English `README.md` has been rewritten according to the same structure and pictures, and the six translations of Traditional Chinese, Japanese, Korean, Spanish, Turkish and Vietnamese have been rewritten accordingly. Draft `README.zh-CN.md` deleted.
- The materials used in README are moved from the draft directory to `docs/media/readme/` and renamed according to the content (such as `app-capsule-order.webp`, `files-bill-chart.webp`). `takes/` and `hero/hero.webp` no longer remain in the draft.
- The first screen is changed back to the full version with the title (2026-11-30). The first screen of the English version is still a movie with a Chinese interface; in the future, the first screen movie in English will be replaced by `hero.webp`. The old gif and new README in `docs/media/` are no longer referenced.

### The ability area is changed to 3×3 grid (2026-11-30)

- The original left picture and right text line: The main text of the GitHub desktop version is 838 pixels wide, and the 38% left column is only about 318. Two 150-wide pictures cannot fit. They are stacked vertically into a long strip. Three lines are about 2000 pixels high, and the right column is another wall of text.
- Changed to a 3×3 grid: 9 pictures are all 220 wide; use cross-column headers for category titles (operation apps, files and calculations each occupy two grids); each grid only contains pictures, one sentence, and one line of description. The original words "can also be said" and small text descriptions in each row are combined into a list grouped by category below the grid. The entire section dropped from about 2700 to about 2350 pixels.
- In the future, when changing this section, first render and check according to the width of 838 pixels (after `gh api markdown` rendering, apply github-markdown-css, and set the text width to 838).
