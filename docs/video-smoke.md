# Android video smoke check

Use a dedicated unlocked QA device running an English Hearth **debug** build, with Hearth Home visible. Set the Android document picker to local **Downloads**, keep cloud accounts off the test device and use portrait mode. Install the APK separately. The script uses an explicit adb serial, Python 3.9+, FFmpeg and ffprobe. It leaves system volume unchanged. Stop other UI drivers before running it.

```sh
python3 scripts/video_smoke.py --serial emulator-5596 --bench
```

Replace the example serial with the intended test device. The script copies the tracked engine bench clip to Movies under a new name and opens its MediaStore URI through Hearth. It checks the starting playhead, plays once and reads new process-specific CraftTiming logs. It opens Export, submits the default H.264 settings, confirms the matching filename in Android DocumentsUI, saves in Downloads and pulls the resulting file. Existing destinations stop the run. The source clip, project and exported file remain on the test device.

The local `build/qa/video-*/` folder contains `report.json` and `export.mp4`. FFmpeg must decode H.264 video and AAC audio without errors. The benchmark expects 90 frames at 640 × 360 and three seconds per stream within 50 ms. Six downsampled grayscale images must have a mean absolute difference below 12 intensity levels from the reference. A simple audio energy check catches silent AAC. The test does not establish frame-perfect parity, audio sync or audible speaker output.

- `playback_ms` includes playback startup. `frame_callbacks` measures frames delivered to the app, independent of screen refresh and encoded frames.
- `submit_to_picker_ms` includes app rendering, opening the system picker and Android UI inspection latency. It excludes copying to Downloads. Profile the native encoder separately.
- A missing debug line, unsupported picker, foreground app change or unexpected dialog can stop the run. Inspect the device before retrying. No logs are cleared or projects deleted.

## Other checks

To measure an existing short video, put its exact name on the Home Continue card. Playback starts at the saved playhead. Use a simple filename with letters, digits, underscores or hyphens. Omitting `--playback-only` also exports and verifies H.264/AAC, with no bench-specific picture or timing assumptions.

```sh
python3 scripts/video_smoke.py --serial emulator-5596 --project Clock.mp4 --playback-only
```

Run the host tests and fixture check without adb. Use the same `--verify` command with a pulled, unedited bench export.

```sh
python3 -m unittest discover -s scripts -p test_video_smoke.py
python3 scripts/video_smoke.py --verify app/src/main/assets/engine-bench/clip.mp4
```

## Check a speed ramp from chat

Use the unedited three-second fixture from the bench run. In Agents choose the project and select **Ramp + play**, or ask “Add a continuous slow-to-fast speed ramp at 75% strength and play it”. Confirm that the review shows both frames, approve the copy and check playback. In the new project export the whole timeline as an original-size H.264 MP4 with AAC. Choose a new filename, copy the completed file to the host and run the check below.

```sh
python3 scripts/video_ramp_check.py /path/to/ramp.mp4
python3 -m unittest discover -s scripts -p 'test_video*.py'
```

The checker decodes the 90 frames, matches ten samples to source frames and compares those positions with the integral of the speed curve. Each row gives the output position, expected source position, closest source frame and mean absolute luma error. It also checks both durations and the pitch of the linked 440 Hz test tone in seven windows. This check is specific to the unmodified bench media and the 75% slow-to-fast curve. Test effect order separately on an existing two-effect stack to avoid altering the picture reference.
