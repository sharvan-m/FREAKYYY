# Freaky privacy policy

Last updated: 28 December 2026

Freaky is an open-source Android assistant. It has no accounts, no ads and no analytics.

## What stays on your phone

- Your Gemini (and optional backup) API key, stored in the app's private storage.
- Your chat history, pictures you send in chats, remembered facts and learned tasks. None of it
  goes into Android's cloud backup.
- Learned tasks: once a result is confirmed on the screen, Freaky keeps the request and the buttons it
  used, to be quicker next time. Tasks about messages, calls, payments, passwords or deleting are never
  kept. When a similar task runs, a short hint from them goes to Gemini with it. See or clear them in
  Settings, "Learned tasks".
- The "Hey Freaky" wake word, which is detected offline on the phone.

## What is sent, and to whom

- **Google Gemini** (generativelanguage.googleapis.com), using your own API key: what you say or
  type, recent chat context, and, while Freaky performs a task in another app, the text on screen
  and a screenshot of it. Tamil and Thanglish replies are also sent there to be spoken in a natural
  voice, unless you pick one of the phone's voices. Google's terms for the Gemini API apply.
  With a free (unpaid) key, Google says it may use what is sent and the answers to improve its products,
  and people may read them after they are separated from your account. It advises against sending
  sensitive or personal information. With a paid key, or in the EEA, Switzerland and the UK, Google says it
  does not use them for that. See https://ai.google.dev/gemini-api/terms
- **Groq** (api.groq.com), only if you add a Groq backup key: the same request text.
- **Open-Meteo** (open-meteo.com), when you ask about the weather: the name of the place. If you
  name no place and have allowed Location, your approximate position instead, rounded to about one
  kilometre.
- **DuckDuckGo, Google News, Wikipedia** and the web pages they list, for questions that need live
  answers: the search words.
- **ExchangeRate-API** (open.er-api.com) and **Coinbase** (api.coinbase.com), when you ask for an
  exchange rate or a crypto price: the currency names only.
- **GitHub** (github.com), to look for and download new versions of Freaky. Nothing about you is sent.
- **Android speech recognition**: your voice after Freaky is woken, handled by your phone's
  speech service.

Nothing is sent to the Freaky developers.

## Permissions

Each permission is optional and only used for the feature named in the setup screen:
microphone (voice), Device control (tapping and typing in apps), contacts and phone (calling,
texting and saving contacts by name), notification access (reading and replying to messages),
modify system settings (brightness and screen timeout), approximate location (weather where you are;
read once per question, never in the background, not saved and not sent to the AI), and install apps (only for Freaky's own
updates, which Android accepts only when they are signed with Freaky's key).

Each one has a switch in Settings. Off means Freaky stops using it everywhere. Switching Device control
off also switches it off in Android. It switches off by itself when a payment or bank app opens. Freaky never opens or changes Accessibility, Developer options or
similar safety settings during a task.

The gallery inside Freaky is shown by Android itself. Freaky only receives the picture you tap.

## Deleting your data

Settings, "Delete my data" removes everything Freaky keeps on your phone, after you type DELETE. You can also delete single
chats. Uninstalling the app removes everything too.

## Children

Freaky is not made for children. Google allows Gemini API keys only for people aged 18 or over.

## Safety

Freaky asks before sending messages, paying, deleting or changing accounts, and never types
passwords or PINs.

## Contact

Open an issue at https://github.com/sharvan-m/FREAKYYY/issues
