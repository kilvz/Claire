---
name: xiaoheihe
display: Heybox
packages: ["com.max.xiaoheihe"]
aliases: ["小黑盒", "Heybox", "heybox", "Xiaoheihe", "xiaoheihe", "黑盒"]
sites: []
open: Heybox
pace: careful
description: Gaming community, game library and store
---
## What it is
Heybox is a gaming community and game data app, package name `com.max.xiaoheihe`. The website is `xiaoheihe.cn`, which is both the official site and the PC/mobile client download page.

## UI
The bottom navigation is 「首页」 (Home) | 「社区」 (Community) | ＋ | 「游戏库」 (Game library) | 「我」 (Me); the ＋ in the middle is the posting entry, not a page switch.

The top of the home page is 「关注」 (Following) / 「推荐」 (Recommended); below it is a horizontally scrollable category bar (「全部」 (All), 「热榜」 (Hot list), 「PC游戏」 (PC games) and several specific games), and there is also a settings icon on the right of the category bar; the feed is a top large-image carousel plus an information list, each item giving the title, time · section and comment count.

The community is a post feed: cards have the author's nickname and level, title, body summary, cover image and section (such as 盒友杂谈 (Fellow users chat), 影之刃零 (Phantom Blade Zero)), and the bottom row is the number of favorites, likes and comments.

The game library has two tabs, 「推荐／榜单」 (Recommended/Charts); at the top is a row of mini programs (「黑盒商城」 (Heybox store), 「喜加一」 (Free game giveaway), 「赛事中心」 (Esports center), 「黑盒语音」 (Heybox voice)), below are two-column game cards under 「为你推荐」 (Recommended for you), with coupon tags, current price, original price, price after coupon, discount percentage, a 「超史低」 (below historical low) mark, chart rank and genre tags.

The top half of the 「我」 (Me) page is the avatar, nickname, level, signature and 「关注/粉丝/收藏/历史浏览」 (Following/Followers/Favorites/History); below are, in order, the two tabs 「数据／动态」 (Stats/Posts), 「我的任务」 (My tasks), 「小程序」 (Mini programs), 「黑盒商城(我的订单)」 (Heybox store (my orders)); further down are binding cards and stats cards for platform pages (Steam, Switch, PSN, Xbox, Epic, mobile games, hardware), then 「心愿单／我的评分」 (Wishlist/My ratings) and the game list (price, rating), filterable by 「全部平台」 (All platforms), 「正在折扣」 (On discount), 「史低」 (Historical low) and 「Steam愿望单」 (Steam wishlist).

The right side of the title bar of the posting page shows 30 (the maximum title length), the body is a separate column, below it is 「添加分区及话题」 (Add section and topic); the bottom toolbar is 「相册」 (Album), 「视频」 (Video), 「游戏库截图」 (Game library screenshot) and 「全部模版」 (All templates); the actual 「发布」 (Publish) is in the top right.

## Features
- **Home/Community**: news and posts are organized by time and section; the numbers on cards are comment count, like count and favorite count, not view count.
- **Search**: the magnifier in the top right of the home page enters search, and the envelope next to it is messages. Usually requires login.
- **Game library**: the price on the card is the price after coupon, and the original price and discount are listed as well; 「更多」 (More) enters the full list, and the 「榜单」 (Charts) tab shows the rankings.
- **Game account management**: entered via the settings icon on the right of the platform page; you can bind Switch/Steam/Epic etc., adjust the size of stat cards and the platform preference order, and games already bound (such as Arknights gacha) are also here.
- **Store and orders**: the Heybox store has entries in the game library mini programs and on the 「我」 (Me) page; the one on the 「我」 page shows my orders.
- **Posting**: 30-character title limit, optional section and topic, supports album, video, game library screenshots and templates.

## Known issues
The feed, popularity, prices and stock are all dynamic content; the price in the game library is the "price after coupon", which changes with events and coupons and cannot be treated as a fixed sale price.

At startup it often pops up a push notification lite-mode prompt and a check-in dialog (check-in gives H coins and experience); these are pop-ups, not obstacles.

The 「我的」 (Me) page and messages only have content after logging in; for unbound platforms, the card shows 「绑定我的…」 (Bind my...) and the corresponding explanation.
