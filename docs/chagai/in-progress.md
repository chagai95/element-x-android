# In progress: voice transcript in notifications

Branch: `chagai/feat/voice-transcript-in-notifications`
Started: 2026-12-06

## What it should do

- A voice / audio / video message notifies at once as before ("Voice message"); when his server has
  the transcript the same notification silently becomes "🎤 the text" (🎥 for a video).
- Lookup only (`GET /apptranscribe/transcript`), six looks at about 15, 30, 60, 105, 165, 240 s.
- Never re-posted once dismissed / read / chat opened; left as it is when no transcript arrives.
- Mark as read, Quick reply, grouping, lock-screen behaviour unchanged; ring notifications untouched.
- Settings → Transcription & translation → "Show transcripts in notifications" (default on).
- Log: `PUSHTRACE kind=transcript step=…`. Detail: `TRANSCRIBE-TRANSLATE.md`.

## Changelog entry (paste into ./release.sh --notes)

Voice message notifications now show the transcript: the notification still appears at once as "Voice message", and when your server has transcribed it (usually within a minute or two) it quietly changes to "🎤 the text" - no second sound, pull it down for a long one. Also for audio and video messages. Never brought back once you dismissed or read it. Switch in Settings > Transcription & translation > "Show transcripts in notifications" (on by default).
