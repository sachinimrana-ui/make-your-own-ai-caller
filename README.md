# Make your own AI caller

A [Claude Code](https://claude.com/claude-code) skill that turns a spare Android phone into an AI receptionist.

- **Answers real phone calls** on your normal SIM, but only if nobody picks up after 4 rings
- **Replies on WhatsApp**
- **Texts missed callers** and lists the calls to return
- **Emails the notes** to your team once a day, with hot leads first
- **Quotes from your price list** and asks you on Telegram, during the call, before it agrees to a booking or a discount (new, not yet tried on real calls)

No calling company, no rented number and no root. You pay for the AI voice by the minute, plus your normal hosting and email accounts.

## Install

```sh
git clone https://github.com/sachinimrana-ui/make-your-own-ai-caller ~/.claude/skills/make-your-own-ai-caller
```

Then tell Claude Code: *"Use make-your-own-ai-caller to set up my phone."*

## How it works

```
SIM call -> call helper on the phone -> phone app -> voice page -> your service on Vercel -> OpenAI voice
                                                                        |
                                                     details -> Postgres -> one email a day
```

Android does not let ordinary apps hear or speak on a SIM call. A small helper, started once over USB debugging, can do it on some phones. After that the phone works without the cable, on mobile data.

## Please read first

- **It may not work on your phone.** It uses parts of Android that are not public, so an Android update can break it and it cannot go on Google Play. It has been used on only one phone (Android 16). The skill tests yours first.
- **Use a spare phone.** USB debugging has to stay on.
- **After a phone restart,** connect the phone to a computer once to start AI calls again.
- **Tell your callers.** The greeting says it is an automated assistant and that the call is noted. Only the AI's instructions make it say so, so test it after every change. Check the rules on consent, automated messages and business SMS in your country.
- **Caller details leave the phone.** They go to OpenAI, your database, your email and, if you use approvals, Telegram. The call conversation itself is not stored by this code; WhatsApp messages are. Data untouched for 90 days is deleted (`KEEP_DAYS`). You need your own privacy notice.
- **WhatsApp replies are not an official WhatsApp feature.** WhatsApp may restrict accounts that automate.
- **Set a spending limit** on your OpenAI key.

You need Android 13 or later, a computer with `adb`, JDK 17+ and the Android SDK build tools, and accounts with OpenAI, Vercel, a Postgres provider and Resend.

Not connected with OpenAI, WhatsApp, Google, Vercel or Resend. No warranty. MIT licence.
