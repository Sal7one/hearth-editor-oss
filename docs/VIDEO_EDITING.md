# Editing video on Android

Use the controls below or open **Chat** in a video project and describe the change in plain English. Both paths depend on the selected clip, playhead and available tracks. This guide uses the English labels in the Android FilmCraft editor.

[First edit](#make-your-first-mp4) · [Timeline](#make-room-on-the-timeline) · [Playback](#check-playback) · [Cuts](#cut-and-keep-sound-in-sync) · [Tracks and sound](#build-a-multitrack-edit) · [Speed](#choose-a-speed-edit) · [Effects](#change-the-look-and-effect-order) · [Chat](#edit-in-plain-english) · [Export](#export-and-recover-a-save)

## Make your first MP4

1. From Home choose **New video** or **Open a video** and pick a short movie with sound. Wait for the picture and timeline to load.
2. Tap the picture clip on **V1**. Drag the ruler to a frame a little before the end of the clip. Tap **Trim** or open **Cut → Trim**.
3. Choose **End** and **End here** when available. If the panel says **Trim video and audio together**, check that the pending end moves on both V1 and A1. Tap **Apply** to keep the trim or **Cancel** to return to the saved edit.
4. Close the inspector, move the playhead back a few seconds and tap **Play**. Tap the monitor to pause.
5. Open **Export** and choose **Match source · H.264**. Keep **Include audio** on and choose **Full timeline** if a range selector appears. Tap **Export file…**. Once rendering finishes, choose a name and destination in Android. Open the saved MP4 and check the last cut with sound.

**Apply** saves an ordinary edit to the project. Use **Undo** to revisit it. Continuous speed curves and effect order have a separate **Apply as copy** review. Accepting one opens a new editable project and leaves the original available. Check which project is open before continuing.

## Make room on the timeline

**Drag the handle above Play** up to enlarge the tracks or down to enlarge the monitor. Where there is room, tap to expand the timeline or return to the default height. Tracks share the available height. Swipe vertically to reach offscreen tracks. On very short windows, the editor keeps one track visible and hides the handle when there is no room to resize.

On wide and near-square windows, the main tools move to a side rail. Drag the vertical divider between the monitor and clip controls to resize them. Close a tool to return to the shortcut grid. Narrow windows keep the shortcut row and bottom toolbar.

| Task | Where to tap or drag |
| --- | --- |
| Separate two close cuts | Pinch out on the timeline or tap the zoom factor when visible. Scroll sideways to follow a zoomed clip. |
| Pick a precise zoom | Pause and tap the time readout beside Play. Under **Zoom at playhead**, choose a level from 1× through 32×. Wide screens can have a lower maximum. |
| Get the whole timeline back | Choose **Fit timeline** in the time readout menu or cycle the zoom factor back to 1×. |
| Land on a cut or frame | Use **Previous cut**, **Next cut** or **Go to frame** in the same menu. Frame numbering starts at zero. Use the arrows beside Play for single frames. |
| Align an edit | Turn on **Snap** to catch nearby boundaries across tracks. Turn it off for fine positioning near a cut. |

While typing a title, dismiss the keyboard to bring the timeline back. If the shortcut row with **Split** is missing, close the inspector. Swipe along the row to see more actions.

## Check playback

Use the diagonal arrows to expand the player. Look beside the playback controls on wide windows or on the picture on narrow ones. Drag the seek bar to review a frame. Tap **×** or Android Back to return to editing. When frame timing and width allow, the outer playback buttons jump to the first and last frames. Resizing the window during playback keeps the clip running. Leaving the app pauses it.

Press **Play** to watch from the playhead. Tap **Pause** or the playing picture to stop. Dragging the ruler during playback seeks and leaves playback paused. Wait for the preview to settle before editing. Use **Retry** if the frame preview fails.

The live preview can skip pictures to follow the audio clock under load. Step through a difficult cut or export a short **Selected time** sample to inspect the rendered frames. Timeline thumbnails and waveform peaks are samples. Listen to the actual mix before judging levels.

## Cut and keep sound in sync

Select the **picture** clip and put the playhead inside it. A matching span on V1 and A1 alone does not establish a link. Check the linked indication in the inspector or **Sound** before you apply an edit.

| Goal | Steps and limits |
| --- | --- |
| Shorten a shot | Open **Cut → Trim**. Drag an eligible edge inward or choose **Start** or **End** and adjust **Frames to remove**. If handles are missing, zoom in until the selected clip is wide enough. One trim can remove up to 300 frames and must leave at least one. |
| Split picture and sound | Pause inside the shot, close the inspector and tap **Split**. All linked members must be unlocked and span the cut. Apply the preview. The right segment on the original track becomes selected. |
| Move an aligned pair | **Cut → Timing → Move** offers free destinations within 300 frames either way. Check both lanes. Occupied positions are skipped, so read the displayed frame offset. |
| Change a cut | Use **Cut → Timing → Roll cut** to move a shared boundary, or **Slip** to change the source section inside a clip. Each needs enough unused source material. |
| Join two shots | Select the intended shot and open **Transition** or **Cut → Clip → Transition**. Review the edge, neighbor and duration. If the requested transition needs more source frames, shorten it or trim the adjacent shots first. |
| Edit independently | **Cut → Clip → Unlink** separates eligible linked material. Use this only when you want picture and sound to move independently. **Duplicate** and clip deletion have narrower single-clip requirements. |

A linked trim or move expects one aligned picture and sound pair on enabled, unlocked tracks. Offsets, extra linked clips, existing transitions or a speed change can block an operation. Finish any pending preview and check the inspector's explanation before changing the link.

## Build a multitrack edit

- **Continue the story.** Open **Media → Insert clips** to add photos or videos at a cut or after the current shot. Play across the join.
- **Layer a shot.** Set the playhead, then use **Media → Overlay** to place a photo or silent movie on a free upper video track. Select the new clip and open **Cut → Transform**. Adjust **Scale**, then **Position** to place it over the main picture. A still can extend past the main cut. Use **Trim → End at V1 cut** when offered.
- **Add a title.** Open **Titles**, enter the words and preview the title on an upper track. Drag the new title on the monitor to position it. Check its timing and apply. Reselect the picture clip before adding a grade or motion to the footage.
- **Add a soundtrack.** Put the playhead at the intended start and use **Sound → Add audio** or **Media → Audio**. Choose a file with a single audio track. FilmCraft places it on an available audio lane. Check the lane label before adjusting the mix.

In **Sound**, select the relevant A-track clip. **Gain** adjusts that clip. **Mute** and **Solo** affect its whole track. Place the playhead inside the clip and use **Listen to mix** when offered to hear a proposed gain together with the other tracks. Apply the change, then check that any temporary solo or mute is cleared before export.

To soften an entrance or exit, choose **Fade** or drag a free fade handle on a sufficiently wide selected audio clip. Review one edge at a time. The handle range is 1–120 frames, capped at ten seconds and by the available audio.

## Choose a speed edit

Select a movie, move the playhead inside it and open **Speed** from the shortcut row or **Cut → Timing → Speed**.

| Desired result | Control | What changes |
| --- | --- | --- |
| A single rate or a target length | **Speed** or **Set duration** | The new span must fit on the picture lane and any linked sound lane. Review the end time. Later material stays in place. |
| A smooth change over the same duration | **Speed curve** | FilmCraft varies source time at each sequence frame. The reviewed project copy keeps one outer clip on the timeline. Linked sound follows the curve and its pitch changes. |
| Distinct changes you can cut separately | **Stepped ramps** | The edit makes five constant-speed sections. Rounding at the cuts can change the total frame count. |

### Review a continuous curve

1. Use a forward 1× movie of 3–3,600 frames with no transition. At 30 fps the maximum is two minutes. The clip and track must be enabled and the track unlocked. Use an unlinked movie or one aligned linked audio partner at 1×.
2. Choose **Rise** for slow to fast, **Fall** for fast to slow, **Pulse** for slow–fast–slow or **Dip** for fast–slow–fast. **Strength** ranges from 1% to 95%. At 75%, Rise goes from 0.25× to 1.75×.
3. Tap **Review curve**. **Before** and **After** compare one point in the timelines. Choose **Apply as copy** and play the new project to judge motion and pitch. **Discard** leaves the original open.
4. To try another curve, reopen the original movie project. The accepted copy uses a nested sequence, which is ineligible for another continuous curve.

For **Stepped ramps**, start with an unlinked 1× movie at least 40 frames long without animation or transitions. There must be no later edits on any track. The accelerating preset uses 50%, 75%, 100%, 125% and 150% sections. Prefer a continuous curve when linked sound must follow the picture.

## Explore the FilmCraft catalog

Select the clip or cut first. The video effects picker lists 126 addable picture effects. Fixed clip properties and graphics use their own controls. The transition picker includes 112 transitions, with direction choices where supported. A transition still needs a suitable cut and enough media on both sides. Preview the change at the edit point. If the result looks wrong, discard the preview and adjust the clip handles first.

## Change the look and effect order

1. Select the correct video clip and place the playhead over a frame with visible detail. Use **Look → Film → Presets** for film looks or **Look → Effects** to add creative effects. Check the target label. With no selection the gallery can target **All video clips**. Apply the preview before starting another edit.
2. Open **Look → Stack**. Pick the effect you want to move. Use **Move up** or **Move down** until the proposed order is right. Fixed entries can prevent a move even when two editable entries are visible.
3. Tap **Review order** and compare **Before** and **After**. **Apply as copy** preserves the original project. The moved effect keeps its parameters and animation. Play the copy to check the whole shot.

For a camera move, choose **Look → Motion** on an eligible picture clip without existing animation. Inspect the preview, apply and play through the shot. For a static placement use **Cut → Transform → Position**.

## Edit in plain English

Open **Chat** from the editor or select the project in **Agents**. Start with a selected clip and a settled preview. No slash commands are needed.

| Ask | What to check before approval |
| --- | --- |
| “Add a continuous slow-to-fast speed ramp at 75% strength and play it” | Verify the selected movie, linked sound and paired playback action. **Copy and play** opens the edited project and starts playback. |
| “Move effect 2 to 1 and export as mp4” | Check the numbered stack on the intended clip. **Copy and review export** opens export settings. You still choose **Export file…** and the destination. |
| “Slowly zoom in on the selected clip” | Review the proposed motion and make sure the target is the movie on the intended track. |
| “Dip to white between clips” | Check the two shots at the cut and choose a duration the available material supports. |

If a request offers several choices, inspect the track and time before choosing. A frame comparison cannot establish timing or sound quality. After approval, play the result or export a sample. See [Agentic Studio](AGENTIC_STUDIO.md) for provider setup, privacy and review behavior.

## Export and recover a save

1. Finish the preview. If prompted, **Apply and continue** includes the current edit. **Keep editing** returns to the editor.
2. Open **Export**. **Full timeline** covers the sequence. **Selected time**, when offered, uses the selected clip's start and end and includes **all tracks** in that span. An overlay and soundtrack at that time will be in the mix if enabled.
3. Choose a quick export. **Match source · H.264** uses the sequence size. **Share · 720p**, **H.264 · 1080p** and **HEVC · 1080p** target 30 fps. Other choices include **ProRes HQ**, **GIF · 12 fps** and **Audio · WAV**. Check the resolved dimensions, frame rate, format and **Include audio**.
4. Tap **Export file…**. During rendering, **Cancel export** requests a stop. Wait for Android's destination picker and save under a new name. Check the finished file in a player, including both ends, motion, overlays and sound.

| Problem | Next step |
| --- | --- |
| Custom settings block export | Choose a quick export to reset conflicting fields. For custom video dimensions enter both width and height using even numbers. Export one file at a time. |
| Rendering fails | Try **Match source · H.264** on a short selection to isolate the issue. The format list alone cannot guarantee encoder support or speed on your device. |
| Rendering finished but saving failed or was interrupted | Check the destination for an existing file first. In the original exporting project, **Retry saving export** reuses the pending render when available. Choose a fresh filename if the previous write is uncertain. |
| You no longer need that render | **Discard pending export** removes the pending result. To include newer project changes, start a fresh export. |

## Check an export

For reproducible output checks see the [video smoke guide](video-smoke.md). For implementation details see the [control map](architecture/VIDEO_CONTROL_MAP.md), [timeline zoom limits](../feature-craft/src/commonMain/kotlin/dev/hearth/feature/craft/CraftTimelineTouch.kt) and [continuous retiming implementation](../backends/craft-extras/src/retime.rs).
