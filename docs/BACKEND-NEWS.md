# «Новости»: the contract between Titan Control and the apps

Version 1. This is what the Android, Windows and iOS apps rely on when they show «Новости», and
what Titan Control promises. The same text is Titan Control's `docs/NEWS-CONTRACT.md`; its code:
`internal/public/news.go` (the endpoint), `internal/config/news.go` (the post and its checks),
`internal/store/news.go` (storage). How each app does it is in §10.

News is its own collection, not part of `titan-config`: it doesn't count towards the config's
64 KB, doesn't change the config's ETag and never goes through the config's draft or history.

## 1. Where the feed is

| App | News URL |
|---|---|
| iOS | Resolve `news` against the `titan-config-url` the subscription response carries: `URL(string: "news", relativeTo: configURL)`, so `https://sub.example.com/titan/v1/config` → `https://sub.example.com/titan/v1/news`. No `titan-config-url` (only the `titan-config` header, or none): no news; the screen shows its empty state. There is no fixed fallback address. |
| Android, Windows | 1. Read `titan-config-url` from the subscription response and keep it with the subscription. 2. Use it only if it is `https` and its host is one of the app's subscription hosts (Android `DeepLinks.isAllowed` / `BuildConfig.SUB_HOSTS`, Windows `Links.isAllowed`). 3. Otherwise, or without the header, use `https://<host of the subscription URL>/titan/v1/news`. 4. Resolve `news` against the config URL as on iOS (OkHttp `HttpUrl.resolve("news")`). |

Redirects to another host are not followed. The reverse proxies of the subscription hosts pass all
of `/titan/` to Titan Control, so the fallback works wherever the config does.

## 2. Request

```
GET /titan/v1/news[?limit=N][&before=<cursor>]
User-Agent: Titan(<OS>/<version>)        Titan(IOS/…), Titan(Android/…), Titan(Windows/…)
x-device-os: iOS | Android | Windows
If-None-Match: "<etag>"                  first page only, and only the ETag of that same URL
```

- HEAD is answered like GET, without a body. Any other method: `405` with `Allow: GET, HEAD`.
- Nothing else is sent: no `x-hwid`, no device model, no subscription id, no cookies. The feed is
  the same for everyone on a platform; what a user has read never leaves the device.
- Timeout 10 s. Android and Windows try a direct connection first and, if that fails while Titan is
  connected, go through the core's local HTTP inbound (as `AccountApi` / `Account.fetch` do).
- The platform comes from `x-device-os` (any case), else the User-Agent, else `?platform=` (for
  people testing with curl; apps send the header). A client that names none ("unknown") gets only
  the posts meant for every platform, with the common texts.
- `limit`: 1–50, default 20; above 50 counts as 50; `0`, negative or not a number → `400`.
- `before`: the `next` of the previous page, as given (opaque, at most 64 characters). A malformed
  one → `400`: drop it and start from the first page.
- The request body is ignored (and capped at 1 KB).

## 3. Response

| Status | Meaning | The app |
|---|---|---|
| `200` | A page, `application/json; charset=utf-8` | Parse it; for the first page store the raw body and ETag |
| `304` | The first page is unchanged (no body) | Keep the cache |
| `400` | Bad `limit` or `before` | A bug on our side: drop the cursor, keep the cache |
| `404` | An older Titan Control without news | "No news": keep the cache, ask again in 6 hours |
| `503` with `Retry-After` | Nothing could be read yet (database down at start) | Keep the cache, try later |

Headers of `200` and `304`: a strong `ETag` (the quoted SHA-256 of the body), `Cache-Control:
no-cache`, `Vary: X-Device-OS, User-Agent`, `X-Content-Type-Options: nosniff`. `If-None-Match` is
compared weakly (`W/` and lists are accepted).

### JSON

```json
{"version":1,
 "items":[
   {"id":"42","at":1795000000,"edited":1795003600,"pinned":true,
    "title":"Новые направления","text":"Финляндия и Казахстан.\nУже в списке.",
    "button":"Тарифы","action":{"type":"tariffs"}},
   {"id":"41","at":1794900000,"title":"Как всё устроено","text":""}
 ],
 "next":"MTc5NDkwMDAwMC40MQ"}
```

| Field | Type | Always | Meaning |
|---|---|---|---|
| `version` | int | yes | `1`. Fields are only ever added; a client keeps reading what it knows. |
| `items` | array | yes | The posts of this page, possibly empty. |
| `next` | string | no | Cursor of the next page; absent on the last page. |
| `id` | string | yes | The post's id, opaque (digits today). Unique and stable. |
| `at` | int | yes | Publish time, unix seconds. Never changes when the post is edited. |
| `edited` | int | no | Last edit of the texts or button after publishing, unix seconds (> `at`). Informational: an edit does **not** make a post unread. |
| `pinned` | bool | no | `true` on the pinned posts that come first on the first page (at most 3). Absent otherwise. |
| `title` | string | yes | 1–80 characters, one line. |
| `text` | string | yes | 0–4000 characters, may be `""`. Plain text with `\n` line breaks (at most two empty lines in a row). Show it verbatim: no Markdown, no HTML, no link detection. |
| `button` | string | no | 1–24 characters. Present exactly when `action` is. |
| `action` | object | no | What the button does: a block's action (below). |

The server already picked the platform's posts and, on iOS, the iPhone's own wording. Platform lists,
schedule and expiry times are never sent: a scheduled post is not in the feed before its time, an
expired, taken-down or deleted one not after.

Order: on the first page the pinned posts first (newest first, at most 3), then `at` descending,
then `id` descending. A fourth and further pinned post keeps its place by date with no `pinned`.
Pinned posts appear on the first page only, never on later ones. Paging is by (`at`, `id`), so a
post published meanwhile never shifts a later page.

Size: a page has `limit` posts besides the pinned ones, or fewer: the server stops adding posts once
the body passes 192 KB. Apps accept bodies up to 512 KB and drop a larger one as a whole.

### Actions

Exactly the actions of the config's blocks (`docs/BACKEND-CONFIG.md` of the app):

| `type` | `value` | Opens |
|---|---|---|
| `url` | `https://…` (≤ 2048), plus optional `"inApp": true` | The browser; with `inApp` the in-app browser where the app has one. Only `https`: anything else hides the button. |
| `tariffs`, `packs` | — | Тарифы / the GB packs (iOS); the cabinet (Android, Windows) |
| `cabinet` | — | Личный кабинет |
| `support` | — | The support link |
| `bot` | — | The bot link the app already uses |
| `screen` | `route`, `pass`, `profile` | That tab (Маршрут / Главная, Проездной / Подписка, Профиль) |
| `copy` | text (≤ 200) | Copies it |
| `deeplink` | `titanvps://<place>`, place one of `route pass profile tariffs packs cabinet support bot` | Does what the action of that name does |

Tolerance: an unknown `type`, a missing or bad `value`, or an action the app can't run right now
(on iOS the `actionRefusal` gates: payments, `otherMethods`, cabinet, bot) keeps the post and hides
its button. An item without a string `id`, an int `at` or a string `title` is dropped on its own;
the rest of the page stays. Unknown fields are ignored.

## 4. Caching and refreshing

- Cache the **first page only**: the raw body, its ETag and the URL it came from. Send
  `If-None-Match` only to that same URL. Android and iOS keep it in a file (not preferences),
  Windows in its data folder, written atomically.
- Later pages: fetched on «Показать ещё» with `?before=<next>` (the same `limit`), kept in memory
  only, without `If-None-Match`. When the first page is fetched again, drop them.
- A post that is no longer on a fresh first page is gone (deleted, taken down or expired): it
  vanishes from the app.
- The server changes the first page by itself when a scheduled post appears or a post expires: a
  `304` is always safe to trust.
- When to ask (each time with `If-None-Match`, so usually a `304` with no body):
  - iOS: on launch and return (with the config), every 10th tick of the 60 s config loop while on
    screen, when Новости opens (force) and on pull-to-refresh. Same gate as the config.
  - Android: after every subscription fetch, on `onStart` at most once a minute, every 15 minutes
    in the foreground, when Новости opens (force), on pull-to-refresh; hourly while connected for
    the notification (§6).
  - Windows: when the state has loaded, on the 30-minute ticker, when the window is shown, when
    Новости opens (force).

## 5. Unread

The same on every platform. Stored on the device only:

- `seenAt`: the newest `at` the user has seen;
- `baseline`: set once, on the first successful fetch: `seenAt = now − 7 days` (device clock), so a
  new install shows the posts of the last week as unread;
- `notifiedAt` (Android, Windows): the newest `at` a notification was raised for.

Rules:

- Unread = items of the first page with `at > seenAt`. `edited` never makes a post unread again.
- Opening Новости sets `seenAt` to the newest `at` on the first page. The posts that were unread at
  that moment keep a «Новое» chip until the screen closes.
- Badge: a dot, or a count capped at «9+».
- Keep these across logout, as the config is kept.

## 6. Notifications (v1)

- Android: the hourly poll while connected raises one local notification «Новости Titan VPS:
  <title>» for a post with `at > notifiedAt`, on its own channel «Новости», only if «Уведомления» is
  on. A tap opens Новости.
- Windows: a tray balloon when a post arrives while the window is hidden, behind the setting
  «Уведомлять о новостях» (on by default). A click opens the window on Новости.
- iOS: none (no push, no background fetch in v1).

## 7. What Titan Control guarantees about the texts

- The iPhone gets only text that passes the owner's word rule (the panel and the command line
  refuse to publish otherwise): no «VPN», «сервер», «подписка» and the rest. Android and Windows
  texts are not checked against it; the iPhone may get its own wording of a post.
- Every platform's text is checked (as a warning) for phrases that read as popularising ways around
  blocks; the operator decides.
- Plain text only: no markup, no links in the text; a link is always a button with a `url` action.
- On iOS a selling link goes only through the gated actions (`tariffs`, `packs`, `cabinet`, `bot`);
  the panel warns about `url` actions to Telegram, a subscription host or a payment page in iPhone
  posts.

## 8. UI words

«Новости», «Новое», «Показать ещё», «Пока новостей нет», «Подробнее», «N новых». None has a word the
word rule forbids, so the same strings work on iOS.

## 9. Checking by hand

```sh
curl -s https://sub.example.com/titan/v1/news -H 'x-device-os: Android'
curl -si https://sub.example.com/titan/v1/news -H 'x-device-os: iOS' -H 'If-None-Match: "<etag>"'
curl -s 'https://sub.example.com/titan/v1/news?limit=5&before=<next>' -A 'Titan(Windows/1.0)'
```

An empty feed is `{"version":1,"items":[]}`; apps can ship before any post exists.

## 10. In the apps

### Android

| What | Where |
|---|---|
| `titan-config-url` read and kept with the subscription | `data/SubscriptionHeaders.kt`, `data/SubscriptionStore.kt` (`SubscriptionInfo.configUrl`) |
| The feed's address (§1): https on `BuildConfig.SUB_HOSTS` only, else the subscription's host | `data/TitanControl.kt` |
| Parser (version 1, lenient, 512 KB), unread rules (§5) | `data/News.kt` |
| Fetch, ETag / 304, 404 → 6 h, cache `filesDir/news.json`, SharedPreferences `news` | `data/NewsRepository.kt` (`TitanApp.news`) |
| When it asks (§4) | `TitanApp` (after each subscription fetch), `MainActivity` (onStart, every 15 min on screen), `MainViewModel.openNews` (force), pull to refresh |
| Профиль → «Приложение» → «Новости» with the unread count, a dot on «Профиль» | `ui/ProfileScreen.kt`, `ui/TitanScreen.kt` |
| The list, the post, «Показать ещё», «Новое», the buttons | `ui/NewsScreen.kt` |
| Hourly poll while connected, channel «Новости», tap → Новости | `vpn/TitanVpnService.kt` (`watchNews`), `MainActivity.EXTRA_OPEN_NEWS` |
| Технический режим | `ui/TechModeScreen.kt`, section «Новости» |

Buttons on Android: `url` opens the browser (the app's own in-app browser is the payment page's,
so `inApp` opens the browser too); `tariffs`, `packs`, `cabinet` open the cabinet on Тарифы, the GB
packs and Подписка (the bot without a cabinet link); `support` the subscription's support link (else
the bot); `bot` the bot; `screen` Главная, Подписка or Профиль; `copy` the clipboard; `deeplink`
the action of its name, never a key import.

On the first successful fetch `notifiedAt` starts at the newest `at` then, so only posts published
after it can raise a notification (the last week still shows as unread). The baseline's "now" is
the device clock, but never later than the answer's `Date`: a clock running ahead would otherwise
put `seenAt` in the future, and it never goes back.

Android's texts use its own words (VPN, сервер, подписка): the iPhone's word rule doesn't apply.

Tests: `SubscriptionHeadersTest`, `TitanControlTest`, `NewsTest`, `NewsUnreadTest`, `FmtTest.postDates`.
