# Transcriptrick

Transcripts and AI summaries from YouTube, Spotify and SoundCloud links, plus MP4 video and MP3 audio downloads of videos and whole playlists from YouTube and most other video sites.

## Install

Download **Transcriptrick-Setup.exe** from the latest release and double-click it:
https://github.com/rickbesada-netizen/-transcriptrick/releases/latest/download/Transcriptrick-Setup.exe

It installs for your Windows user only, so no admin password is needed, and adds Transcriptrick to the Start menu. Python is not needed. If Windows says it protected your PC, choose **More info**, then **Run anyway**: the app isn't code-signed, which is what triggers that warning.

Transcriptrick opens in its own window. Close the window to quit.

## Using it

- **Transcribe**: paste a link and press Transcribe. Playlists let you tick which items to include.
- **Download**: paste a video or playlist link and press Download, then choose MP4 video (with quality) or MP3 audio. Files go to `Downloads\Transcriptrick`, with a folder per playlist. Change the folder in Settings.
- **Whole channels**: paste a YouTube channel link (for example `youtube.com/@name`) and press Download or Transcribe. The channel opens as a grid of thumbnails that keeps filling in as its videos are found. Click videos to tick them, shift-click to tick everything in between, or use Select all, Invert and the title filter. Switch between Videos, Shorts and Live at the top. The bar at the bottom downloads the ticked videos as MP4 or MP3 (into a folder named after the channel) or transcribes them. Any playlist also has a **Grid view** button in its picker.
- **Summaries**: add a free Groq key in Settings (https://console.groq.com/keys). The same key makes transcription much faster.

Spotify's audio is copy-protected, so Spotify links can be transcribed (from lyrics or the podcast's public feed) but not downloaded.

Transcriptrick updates itself. When it opens, and every few hours after that, it checks GitHub for a new release and downloads it in the background. A yellow bar then offers **Restart and update**: the app closes, installs the new version quietly and opens again. Any download that was running starts again afterwards. You can also choose **Check for updates** in Settings, or turn off automatic downloading there.

The video downloader (yt-dlp) also updates itself in the background, and that update takes effect the next time Transcriptrick starts.

## Your data

Transcripts, settings and keys are stored in `%LOCALAPPDATA%\Transcriptrick`. Uninstalling keeps them, so reinstalling picks up where you left off.

## Developers

Run from source with `START.bat` (Windows) or `./start.sh`. Tests: `python -m pytest tests`. Each push to main builds the installer on GitHub Actions and publishes it as a release named after the version in `app/__init__.py`.
