# RatChef

Android app that turns an Instagram reel into a clean recipe: ingredients, short numbered steps, a portion
scaler, and a shopping list that merges amounts across recipes. No server needed.

## How it works

1. In Instagram tap **Share → RatChef** on a reel (or copy the link and paste it into the app).
2. The app loads the reel's public caption, the same way a browser does.
3. An **offline parser** on the phone turns the caption into a recipe (English and German): it recognises
   headers like *Ingredients / Zutaten / Method / Zubereitung*, emoji bullets, keycap steps like 1️⃣,
   comma lists, trailing amounts like "Mehl: 200 g", and ranges. It also filters out hashtags, macros and "follow for more" lines.
4. Only if the parser isn't sure (or you choose "Always"), the caption text goes to **Gemini** (free tier)
   for conversion. This is optional; without an API key everything stays offline.
5. With **Metric units** on (Settings, default), cups/oz/lb show as g or ml and °F as °C; tsp/tbsp stay.
6. Tap − / + to scale portions, then **Add to shopping list**. The list adds matching items together
   (e.g. 1 cup + 100 ml cream = 340 ml) and shows which recipe each item came from.

### Where recipes can come from

- **Instagram reels/posts.** Since late 2025 Instagram answers plain requests with an empty page and refuses the
  logged-in API. RatChef therefore opens the reel in an invisible built-in browser and reads the caption from the
  finished page (public embed page first, then the full post page with your Instagram login if you signed in).
- **Screenshots of a caption.** If Instagram still won't show it: open the caption, take one or more screenshots
  while scrolling, then share them to RatChef or tap *Screenshots*. Text recognition runs on the phone (Google ML
  Kit, offline); overlapping parts and Instagram's buttons/likes are removed.
- **Recipe websites**, including "print recipe" pages: the schema.org recipe data nearly every recipe site embeds,
  or the markup of WP Recipe Maker / Tasty Recipes / Mediavine Create. No AI needed. Pages that block plain requests
  are opened in the invisible browser; anything else falls back to the page text.
- **YouTube** videos and Shorts (description + Gemini watching the video).

### Gemini busy?

Overloaded/rate-limited answers (429, 5xx, timeouts, cut-off answers) are retried up to 6 times with growing pauses
(2–30 s, or what Gemini asks for), then once with `gemini-flash-latest`. If it is still busy, the offline version is
saved and marked; RatChef improves it automatically (every 10 minutes while open, or *Try now* on the recipe).

## Cooking, planning, sharing

- **Cook mode** ("Start cooking"): one step per page in big type, the ingredients each step needs, tap-to-start timers for every time in the text (alarm + notification, even with the app closed). The screen stays on. Wave a hand over the top of the phone for the next step (twice = back); optional read-aloud.
- **Week plan** tab: put recipes on days with portions, then "Put the week on the shopping list".
- **Your layer** on each recipe: favourite, 1–5 stars, notes, collections, "cooked N× · last X ago". Filter by favourites and collections.
- **Share link**: the recipe travels inside the link (compressed, after `#`), and `docs/index.html` (GitHub Pages) shows it on any phone, iPhone included, with portions, a copyable shopping list and a cook mode with timers. Nothing is uploaded; the page never sees the recipe server-side. Share such a link back to RatChef to save it.
- **Creator comments**: when the caption is only half a recipe or says "recipe in the comments 👇", RatChef also reads the comments the creator wrote under their own post (pinned first) and parses caption + comment together. Other people's comments are ignored. Comments come from the embed page and, while you're signed in to Instagram in the app, from the comment list instagram.com loads.
- **Method-only captions**: when a reel lists no ingredients, they are pulled out of the steps ("fry 200 g bacon…") and marked as derived.

## Build

**Android Studio:** open this folder, let Gradle sync, press Run. You need Android Studio Ladybug (2024.2)
or newer, and the phone must run Android 8.0 or later.

**No Android Studio:** every push to `main` runs the tests, builds the APK and publishes it as a GitHub
Release. The newest APK is always at `https://github.com/i-nazuma/RatChef/releases/latest/download/RatChef.apk`.

All builds are signed with the same key (`app/ratchef-sideload.jks`), so a new APK installs over the old one
and keeps your data. The key is only for sideloading; don't reuse it for a Play Store release.

**Command line:** `./gradlew assembleRelease` → `app/build/outputs/apk/release/app-release.apk`
(signed with the debug key, which is fine for personal sideloading).

## Gemini key (optional)

Create a free key at https://aistudio.google.com/apikey and paste it in **Settings**. The default model is
`gemini-flash-lite-latest`, an alias Google keeps pointing at the current Flash-Lite model. If Google retires it, you can change the model in Settings.

## Code map

| Path | What |
| --- | --- |
| `core/RecipeParser.java` | Caption → recipe rules (plain JVM, unit-tested) |
| `core/Quantities.java`, `core/Units.java` | Amount parsing, unit aliases (EN/DE), ½-style formatting |
| `core/ShoppingMerger.java` | Adding up shopping-list items, g→kg / ml→l |
| `net/CaptionFetcher.kt` | Reel link → caption (signed-in media info, embed page, JSON, og:description) |
| `net/InstagramSession.kt`, `ui/InstagramLoginScreen.kt` | Optional Instagram sign-in (WebView cookies) |
| `core/Metric.java` | cups/oz/lb → g/ml, °F → °C, inches → cm |
| `net/GeminiClient.kt` | Optional AI conversion with a JSON schema |
| `data/Store.kt` | JSON files in private app storage, settings |
| `ui/*` | Jetpack Compose screens |

The parser core is plain Java so it runs in JVM unit tests: `./gradlew testDebugUnitTest`.

## Limits

- Instagram has no official API for captions. If Instagram changes its pages, automatic fetching can break;
  pasting the caption still works.
- Recipes that are only spoken in the video (not written in the caption) aren't captured.
- Google Keep has no public API for personal accounts, so the shopping list lives in the app. The Share button exports it as text.
