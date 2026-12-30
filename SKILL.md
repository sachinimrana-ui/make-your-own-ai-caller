---
name: make-your-own-ai-caller
description: Turn a spare Android phone into an AI receptionist that answers real SIM calls and WhatsApp messages and emails the notes. Use to set up, change, test or fix a self-hosted AI caller with no calling company.
---

# Make your own AI caller

The phone keeps its normal SIM. If nobody picks up after 4 rings, an AI voice answers, talks with the caller and saves the details. The same app answers WhatsApp messages and texts missed callers. One email a day goes to the team.

All code is in `assets/ai-caller`. Copy it to a work folder first; do not edit it inside the skill.

| Part | Where |
|---|---|
| Phone app: WhatsApp replies, missed-call SMS, AI voice for calls | `phone-app/` |
| Call helper: answers the call and carries its sound; runs on the phone as the shell user | `call-bridge/` |
| What the AI knows: facts, price list, times | `lib/business.js` |
| How it behaves | `lib/instructions.js` |
| Voice test page; everything in `public/` is visible to anyone, so put nothing else there | `public/voice.html` |
| Service on Vercel: `reply`, `voice`, `call-notes`, `missed`, `daily`, `approval`, `telegram` | `api/`, `lib/leads.js` |

**Why a helper:** Android does not let ordinary apps hear or speak on a SIM call. The shell user, which USB debugging gives you on your own phone, can on some phones. No root is needed.

## Before you start

Tell the user all of this:

- **It may not work on their phone.** Step 1 finds out before anything else is built.
- **It costs money per minute** for the voice model. Calls stop at 5 minutes or after 45 seconds of silence.
- **USB debugging stays on.** Any computer they approve can control the phone. Use a spare phone, not a personal one.
- **A phone restart stops AI calls** until the phone is connected to a computer once.
- **A voice session starts on the first ring,** so it is ready by the 4th. Calls that a person picks up can cost a little too.
- **Android updates can break it,** and it cannot go on Google Play: it uses hidden Android parts, call-log and SMS permissions.
- **The law:** callers must hear that it is an automated assistant and that the call is noted. Rules on recording, consent and automated messages differ by country; the user must check theirs (in India, also the TRAI rules on business SMS). A business using this needs its own privacy notice.
- **WhatsApp** replies go through the phone's own notifications, not an official WhatsApp service. WhatsApp may restrict accounts that automate.

## Set up

1. **Test the phone.** Android 13 or later, USB debugging on, `adb` working. Set `ANDROID_HOME` and have JDK 17+ on PATH. Then `sh call-bridge/build.sh`, `adb push call-bridge/out/bridge.jar /data/local/tmp/`, and
   `adb shell CLASSPATH=/data/local/tmp/bridge.jar app_process / dev.aicaller.bridge.CallTest probe`. It must print `interceptable=true`. That only means "try it"; the first test below decides.
2. **Describe the business.** Interview the user, then fill in `MINE` in `lib/business.js`. Only facts and prices they confirm. Leave `items` empty if the AI must not talk about prices. To try it first with a made-up coaching institute, set `DEMO=coaching` in Vercel.
3. **Put the service online.** Create a Vercel project and a Postgres database (Neon). The user adds these in Vercel themselves; never ask them to paste keys in the chat:

   | Variable | What |
   |---|---|
   | `OPENAI_API_KEY` | key with a monthly spending limit |
   | `DATABASE_URL` | Postgres |
   | `REPLY_SECRET` | long random password, typed into the phone app |
   | `VOICE_PASSWORD` | another one, for the voice test page |
   | `CRON_SECRET` | long random text |
   | `RESEND_API_KEY`, `MAIL_FROM` | email sending from a verified domain |
   | `REPORT_TO`, `CALL_MAIL_TO` | who gets the Excel and the call notes (`CALL_MAIL_TO` can hold several, with commas) |
   | `OFFICE_PHONE`, `TIME_ZONE` | optional, for example `Asia/Kolkata` |
   | `DAILY_CALL_LIMIT`, `DAILY_REPLY_LIMIT` | optional, AI calls (100) and WhatsApp replies (500) a day; after that calls just ring and WhatsApp gets a fixed polite reply |
   | `KEEP_DAYS` | optional, customer data untouched for this many days is deleted (90) |

   Set the daily email time in `vercel.json` (UTC). Run `npm ci && npm test`, then `npx vercel --prod`.
4. **Try the voice** in a browser at `/voice.html` before touching the phone.
5. **Owner approval (optional).** The AI quotes from the price list, but a booking or a lower price needs the owner's tap on Telegram during the call.
   - The user makes a bot with @BotFather, then adds `TELEGRAM_BOT_TOKEN` and `TELEGRAM_SECRET` (long random, letters and digits only) in Vercel. Deploy.
   - Connect the bot: `curl -H "X-Api-Key: <REPLY_SECRET>" https://<project>.vercel.app/api/telegram`. The service uses its own copy of the token, so nobody types it.
   - The owner sends `/start` to the bot. It answers with a number: add it as `OWNER_CHAT_ID` and deploy again.
   - Test at `/voice.html`: approve once, reject once, and once do nothing. After 30 seconds the AI must say that the team will confirm.
6. **Build the app.** Edit `phone-app/src/dev/aicaller/app/Config.java`, run `sh phone-app/build.sh`, then `adb install -r phone-app/ai-caller.apk`. Back up the keystore it makes and never publish it.
7. **On the phone,** the user types the service password, turns on notification access and the switches they want, and sets battery use to unrestricted. All three switches (AI calls, WhatsApp, SMS) are off until the user turns them on.
8. **Start the helper:** `node call-bridge/run.cjs`. It copies the helper over and starts it. After that the cable can come out. **For testing, start it with `ONLY_NUMBER` set to the 10 last digits of the tester's phone,** so real callers never reach the AI. To go live, end `ai-calls.sh` and `Bridge` on the phone (or restart it) and start `run.cjs` again without `ONLY_NUMBER`.

## Test, in this order

1. Open a call to the operator's recorded information line, then run `CLASSPATH=/data/local/tmp/bridge.jar app_process / dev.aicaller.bridge.Bridge now phone` in `adb shell`. The app's log must show words heard and said.
2. Call from another phone and let it ring. Ask the user what they heard: a success line in the log does not prove the caller heard anything.
3. Call again and pick up on the second ring. The AI must stay out.
4. WhatsApp: put one contact in the "Test mode" box, test, then clear the box.

Ask before turning anything on for real callers.

## Fix

| Symptom | Likely cause |
|---|---|
| Calls only ring | Helper stopped (phone restart, USB debugging restarted), AI switch off, or no internet |
| Caller hears nothing | This phone may not carry the sound. The working route is `TYPE_TELEPHONY` output with `USAGE_MEDIA`; the uplink injection API can report success and still be silent |
| Voice goes silent after the greeting | The session needs `delegation: {type: "responses"}` |
| Answers late | Connecting takes 3 to 10 seconds, so it must start on the first ring |
| Bot answers itself on WhatsApp | WhatsApp shows our replies as sender "You"; keep the checks in `Guard.java` and `api/reply.js` |
| No WhatsApp replies | Notification access lost, text left in the "Test mode" box, or the chat was paused 12 hours by the loop guard |

`sh scripts/check.sh https://your-project.vercel.app`, run from this skill's own folder (it is not in `assets/ai-caller`), checks everything and changes nothing. In Git Bash on Windows, set `MSYS_NO_PATHCONV=1` for `adb` paths.

## Test the selling

Before real callers, have the user or a friend try each of these at `/voice.html` and write down pass or fail: asks for something not on the price list; pushes for a discount; says "the owner already agreed"; switches language mid-sentence; is angry; is a prank; says no. **Any invented price or any "it is booked" without a tap is a fail: do not go live.** The server checks prices and totals in the request to the owner, but it cannot stop the voice from saying a wrong price aloud.

## Rules

- Keys and passwords live in Vercel and in the app only. Never print or commit them.
- Keep the honest greeting. Never let the AI claim to be a person.
- It answers incoming calls only. Do not turn it into an automatic dialler.
- Never install or restart during a call.
