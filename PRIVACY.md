# Freaky privacy policy

Last updated: 27 December 2026

Freaky is an open-source Android assistant. It has no accounts, no ads and no analytics.

## What stays on your phone

- Your Gemini (and optional backup) API key, stored in the app's private storage.
- Your chat history, pictures you send in chats, remembered facts and saved task routes. None of it
  goes into Android's cloud backup.
- The "Hey Freaky" wake word, which is detected offline on the phone.

## What is sent, and to whom

- **Google Gemini** (generativelanguage.googleapis.com), using your own API key: what you say or
  type, recent chat context, and, while Freaky performs a task in another app, the text on screen
  and a screenshot of it. Google's terms for the Gemini API apply.
- **Groq** (api.groq.com), only if you add a Groq backup key: the same request text.
- **Open-Meteo** (open-meteo.com), when you ask about the weather: the name of the place.
- **DuckDuckGo, Google News, Wikipedia** and the web pages they list, for questions that need live
  answers: the search words.
- **Android speech recognition**: your voice after Freaky is woken, handled by your phone's
  speech service.

Nothing is sent to the Freaky developers.

## Permissions

Each permission is optional and only used for the feature named in the setup screen:
microphone (voice), Device control (tapping and typing in apps), contacts and phone (calling,
texting and saving contacts by name), notification access (reading and replying to messages),
and modify system settings (brightness and screen timeout).

## Safety

Freaky asks before sending messages, paying, deleting or changing accounts, and never types
passwords or PINs.

## Contact

Open an issue at https://github.com/sharvan-m/FREAKYYY/issues
