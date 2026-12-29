# Video command inventory

These groups describe the captured engine registry. Assignment to a group does not establish support in the UI, automation or export. Use the current [feature guides](../../FEATURES.md) to check the available workflows.

### audio (5)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `audio.voiceover.settings` | Voice-Over Record Settings | VD07 | yes |
| ⏳ | `audio.voiceover.start` | Start Voice-over Recording | VD07 | yes |
| ⏳ | `audio.voiceover.sync` | Sync Voice-over Capture | VD07 | yes |
| ⏳ | `audio.voiceover.stop` | Stop Voice-over Recording | VD07 | yes |
| ⏳ | `audio.toggleScrubbing` | Toggle Audio During Scrubbing | VD07 | yes |

### captions (23)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `captions.newTrack` | Add New Caption Track… | VD12 | yes |
| ⏳ | `captions.deleteTrack` | Delete Caption Track | VD12 | yes |
| ⏳ | `captions.setTrack` | Caption Track Settings | VD12 | yes |
| ⏳ | `captions.setStyle` | Caption Track Style | VD12 | yes |
| ⏳ | `captions.add` | Add Caption at Playhead | VD12 | yes |
| ⏳ | `captions.split` | Split Caption | VD12 | yes |
| ⏳ | `captions.merge` | Merge Captions | VD12 | yes |
| ⏳ | `captions.setText` | Edit Caption Text | VD12 | yes |
| ⏳ | `captions.setTimes` | Set Caption In/Out | VD12 | yes |
| ⏳ | `captions.trim` | Trim Caption | VD12 | yes |
| ⏳ | `captions.move` | Move Captions | VD12 | yes |
| ⏳ | `captions.duplicate` | Duplicate Captions | VD12 | yes |
| ⏳ | `captions.delete` | Delete Captions | VD12 | yes |
| ⏳ | `captions.select` | Select Captions | VD12 | yes |
| ⏳ | `captions.goTo` | Go to Caption | VD12 | yes |
| ⏳ | `captions.next` | Go to Next Caption Segment | VD12 | yes |
| ⏳ | `captions.previous` | Go to Previous Caption Segment | VD12 | yes |
| ⏳ | `captions.showAll` | Show All Caption Tracks | VD12 | yes |
| ⏳ | `captions.showActiveOnly` | Show Active Caption Tracks Only | VD12 | yes |
| ⏳ | `captions.hideAll` | Hide All Caption Tracks | VD12 | yes |
| ⏳ | `captions.import` | Import Captions… | VD12 | yes |
| ⏳ | `captions.export` | Captions… | VD12 | yes |
| ⏳ | `captions.list` | List Captions | VD12 | no |

### clip (57)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| 🟡 | `clip.rename` | Rename… | VD05 | yes |
| ⏳ | `clip.makeSubclip` | Make Subclip… | VD05 | yes |
| ⏳ | `clip.editSubclip` | Edit Subclip… | VD05 | yes |
| ⏳ | `clip.editOffline` | Edit Offline… | VD05 | yes |
| ⏳ | `clip.sourceSettings` | Source Settings… | VD05 | no |
| ⏳ | `clip.audioChannels` | Audio Channels… | VD07 | yes |
| ⏳ | `clip.interpretFootage` | Interpret Footage… | VD05 | yes |
| ⏳ | `clip.modifyTimecode` | Timecode… | VD05 | yes |
| ⏳ | `clip.frameHoldOptions` | Frame Hold Options… | VD08 | yes |
| ⏳ | `clip.frameHold` | Add Frame Hold | VD08 | yes |
| ⏳ | `clip.insertFrameHoldSegment` | Insert Frame Hold Segment | VD08 | yes |
| ⏳ | `clip.fieldOptions` | Field Options… | VD05 | yes |
| ⏳ | `clip.timeInterpolation.frameSampling` | Frame Sampling | VD08 | yes |
| ⏳ | `clip.timeInterpolation.frameBlending` | Frame Blending | VD08 | yes |
| ⏳ | `clip.timeInterpolation.opticalFlow` | Optical Flow | VD08 | yes |
| 🟡 | `clip.scaleToFrameSize` | Scale to Frame Size | VD09 | yes |
| ⏳ | `clip.fitToFrame` | Fit to frame | VD05 | yes |
| ⏳ | `clip.fillFrame` | Fill frame | VD05 | yes |
| 🟡 | `clip.audioGain` | Audio Gain… | VD07 | yes |
| ⏳ | `clip.breakoutToMono` | Breakout to Mono | VD05 | yes |
| ⏳ | `clip.extractAudio` | Extract Audio | VD07 | yes |
| ⏳ | `clip.speedDuration` | Speed/Duration… | VD08 | yes |
| ⏳ | `clip.sceneEditDetection` | Scene Edit Detection… | VD05 | yes |
| ⏳ | `clip.enable` | Enable | VD05 | yes |
| 🟡 | `clip.link` | Link | VD05 | yes |
| ⏳ | `clip.group` | Group | VD05 | yes |
| ⏳ | `clip.ungroup` | Ungroup | VD05 | yes |
| ⏳ | `clip.audioPeak` | Audio Clip Peak Amplitude | VD07 | no |
| ⏳ | `clip.nest` | Nest… | VD05 | yes |
| ⏳ | `clip.revealInProject` | Reveal in Project | VD05 | yes |
| ⏳ | `clip.replaceFromSource` | From Source Monitor | VD05 | yes |
| ⏳ | `clip.replaceFromSourceMatchFrame` | From Source Monitor, Match Frame | VD05 | yes |
| ⏳ | `clip.replaceFromBin` | From Bin | VD05 | yes |
| ⏳ | `clip.restoreCaptionsFromSource` | Restore Captions from Source Clip | VD05 | yes |
| ⏳ | `clip.updateMetadata` | Update Metadata… | VD05 | yes |
| ⏳ | `clip.generateAudioWaveform` | Generate Audio Waveform | VD07 | no |
| ⏳ | `clip.automateToSequence` | Automate to Sequence… | VD05 | yes |
| ⏳ | `clip.synchronize` | Synchronize… | VD05 | yes |
| ⏳ | `clip.mergeClips` | Merge Clips… | VD05 | yes |
| ⏳ | `clip.createMulticam` | Create Multi-Camera Source Sequence… | VD05 | yes |
| ⏳ | `clip.multicamEnable` | Enable | VD05 | yes |
| ⏳ | `clip.multicamFlatten` | Flatten | VD05 | yes |
| ⏳ | `clip.remix.enable` | Enable Remix | VD08 | yes |
| ⏳ | `clip.remix.properties` | Remix Properties… | VD08 | yes |
| ⏳ | `clip.remix.revert` | Revert Remix | VD08 | yes |
| ⏳ | `clip.remix` | Remix | VD08 | yes |
| ⏳ | `clip.volumeUp` | Increase Clip Volume | VD07 | yes |
| ⏳ | `clip.volumeDown` | Decrease Clip Volume | VD07 | yes |
| ⏳ | `clip.volumeUpMany` | Increase Clip Volume Many | VD07 | yes |
| ⏳ | `clip.volumeDownMany` | Decrease Clip Volume Many | VD07 | yes |
| ⏳ | `clip.nudgeVolumeUp1` | Nudge Volume +1dB | VD07 | yes |
| ⏳ | `clip.nudgeVolumeUp3` | Nudge Volume +3dB | VD07 | yes |
| ⏳ | `clip.nudgeVolumeDown1` | Nudge Volume -1dB | VD07 | yes |
| ⏳ | `clip.nudgeVolumeDown3` | Nudge Volume -3dB | VD07 | yes |
| ⏳ | `clip.setPosterFrame` | Set Poster Frame | VD05 | yes |
| ⏳ | `clip.clearPosterFrame` | Clear Poster Frame | VD05 | yes |
| ⏳ | `clip.setTimeInterpolation` | Set Time Interpolation | VD08 | yes |

### clipMixer (4)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `clipMixer.set` | Audio Clip Mixer Adjust | VD07 | yes |
| ⏳ | `clipMixer.setMode` | Audio Clip Mixer Automation Mode | VD07 | no |
| ⏳ | `clipMixer.touch` | Touch Clip Mixer Control | VD07 | no |
| ⏳ | `clipMixer.release` | Release Clip Mixer Control | VD07 | yes |

### color (1)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `color.spaces` | List Colour Spaces | VD10 | no |

### command (1)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `command.list` | List Commands | VD20 | no |

### edit (39)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `edit.undo` | Undo | VD01 | yes |
| ⏳ | `edit.redo` | Redo | VD01 | yes |
| ⏳ | `edit.cut` | Cut | VD05 | yes |
| ⏳ | `edit.copy` | Copy | VD05 | yes |
| ⏳ | `edit.paste` | Paste | VD05 | yes |
| ⏳ | `edit.pasteInsert` | Paste Insert | VD05 | yes |
| ⏳ | `edit.pasteAttributes` | Paste Attributes… | VD05 | yes |
| ⏳ | `edit.removeAttributes` | Remove Attributes… | VD05 | yes |
| ⏳ | `edit.clear` | Clear | VD05 | yes |
| ⏳ | `edit.rippleDelete` | Ripple Delete | VD05 | yes |
| ⏳ | `edit.rippleDeleteHead` | Ripple Delete Head Frame | VD05 | yes |
| ⏳ | `edit.selectAll` | Select All | VD05 | yes |
| ⏳ | `edit.selectAllMatching` | Select All Matching | VD05 | yes |
| ⏳ | `edit.deselectAll` | Deselect All | VD05 | yes |
| ⏳ | `edit.find` | Find… | VD05 | yes |
| ⏳ | `edit.findNext` | Find Next | VD05 | yes |
| ⏳ | `edit.duplicate` | Duplicate | VD05 | yes |
| ⏳ | `edit.selectLabelGroup` | Select Label Group | VD14 | yes |
| ⏳ | `edit.label.violet` | Violet | VD14 | yes |
| ⏳ | `edit.label.iris` | Iris | VD14 | yes |
| ⏳ | `edit.label.caribbean` | Caribbean | VD14 | yes |
| ⏳ | `edit.label.lavender` | Lavender | VD14 | yes |
| ⏳ | `edit.label.cerulean` | Cerulean | VD14 | yes |
| ⏳ | `edit.label.forest` | Forest | VD14 | yes |
| ⏳ | `edit.label.rose` | Rose | VD14 | yes |
| ⏳ | `edit.label.mango` | Mango | VD14 | yes |
| ⏳ | `edit.label.purple` | Purple | VD14 | yes |
| ⏳ | `edit.label.blue` | Blue | VD14 | yes |
| ⏳ | `edit.label.teal` | Teal | VD14 | yes |
| ⏳ | `edit.label.magenta` | Magenta | VD14 | yes |
| ⏳ | `edit.label.tan` | Tan | VD14 | yes |
| ⏳ | `edit.label.green` | Green | VD14 | yes |
| ⏳ | `edit.label.brown` | Brown | VD14 | yes |
| ⏳ | `edit.label.yellow` | Yellow | VD14 | yes |
| ⏳ | `edit.removeUnused` | Remove Unused | VD05 | yes |
| ⏳ | `edit.consolidateDuplicates` | Consolidate Duplicates | VD05 | yes |
| ⏳ | `edit.editOriginal` | Edit Original | VD05 | yes |
| ⏳ | `edit.label` | Label | VD14 | yes |
| ⏳ | `edit.pasteMedia` | Paste Media | VD05 | yes |

### effects (16)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `effects.apply` | Apply Effect | VD10 | yes |
| ⏳ | `effects.remove` | Remove Effect | VD10 | yes |
| ⏳ | `effects.select` | Select Effect | VD10 | no |
| ⏳ | `effects.setParam` | Set Effect Parameter | VD10 | yes |
| ⏳ | `effects.toggleAnimation` | Toggle Animation | VD13 | yes |
| ⏳ | `effects.toggleEnabled` | Toggle Effect | VD10 | yes |
| ⏳ | `effects.reset` | Reset Effect | VD10 | yes |
| ⏳ | `effects.resetParam` | Reset Parameter | VD10 | yes |
| ⏳ | `effects.addKeyframe` | Add/Remove Keyframe | VD13 | yes |
| ⏳ | `effects.deleteKeyframe` | Delete Keyframe | VD13 | yes |
| ⏳ | `effects.moveKeyframe` | Move Keyframe | VD13 | yes |
| ⏳ | `effects.moveKeyframes` | Move Keyframes | VD13 | yes |
| ⏳ | `effects.setInterpolation` | Keyframe Interpolation | VD13 | yes |
| ⏳ | `effects.setKeyframe` | Edit Keyframe | VD13 | yes |
| ⏳ | `effects.list` | List Effects | VD10 | no |
| ⏳ | `effects.setDefaultTransition` | Set Selected as Default Transition | VD11 | yes |

### essentialSound (9)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `essentialSound.inspect` | Inspect Essential Sound | VD07 | no |
| ⏳ | `essentialSound.setType` | Set Audio Type | VD07 | yes |
| ⏳ | `essentialSound.clearType` | Clear Audio Type | VD07 | yes |
| ⏳ | `essentialSound.set` | Essential Sound Setting | VD07 | yes |
| ⏳ | `essentialSound.applyPreset` | Apply Sound Preset | VD07 | yes |
| ⏳ | `essentialSound.savePreset` | Save Sound Preset | VD07 | yes |
| ⏳ | `essentialSound.deletePreset` | Delete Sound Preset | VD07 | yes |
| ⏳ | `essentialSound.autoMatch` | Auto-Match Loudness | VD07 | yes |
| ⏳ | `essentialSound.generateDucking` | Generate Ducking Keyframes | VD07 | yes |

### events (2)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `events.list` | List Events | VD20 | no |
| ⏳ | `events.clear` | Clear All Events | VD20 | yes |

### export (19)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `export.presets.list` | List Export Presets | VD17 | no |
| ⏳ | `export.presets.get` | Get Export Preset | VD17 | no |
| ⏳ | `export.presets.save` | Save Export Preset | VD17 | yes |
| ⏳ | `export.presets.delete` | Delete Export Preset | VD17 | yes |
| ⏳ | `export.presets.favorite` | Favorite Export Preset | VD17 | yes |
| ⏳ | `export.presets.import` | Import Export Presets | VD17 | yes |
| ⏳ | `export.presets.export` | Export Export Presets | VD17 | no |
| ⏳ | `export.formats` | List Export Formats | VD17 | no |
| ⏳ | `export.resolve` | Resolve Export Settings | VD17 | no |
| ⏳ | `export.queue.add` | Send to Export Queue | VD17 | yes |
| ⏳ | `export.queue.list` | List Export Queue | VD17 | no |
| ⏳ | `export.queue.start` | Start Export Queue | VD17 | yes |
| ⏳ | `export.queue.stop` | Stop Export Queue | VD17 | yes |
| ⏳ | `export.queue.cancel` | Cancel Queued Export | VD17 | yes |
| ⏳ | `export.queue.retry` | Retry Queued Export | VD17 | yes |
| ⏳ | `export.queue.remove` | Remove Queued Export | VD17 | yes |
| ⏳ | `export.queue.move` | Reorder Queued Export | VD17 | yes |
| ⏳ | `export.queue.clear` | Clear Finished Exports | VD17 | yes |
| ⏳ | `export.quick` | Quick Export | VD17 | yes |

### file (57)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `file.newProject` | Project… | VD01 | yes |
| ⏳ | `file.openDemoProject` | Demo Project | VD01 | yes |
| ⏳ | `file.newSequence` | Sequence… | VD16 | yes |
| ⏳ | `file.newSequenceFromClip` | Sequence From Clip | VD16 | yes |
| ⏳ | `file.newBin` | Bin | VD01 | yes |
| ⏳ | `file.newBinFromSelection` | Bin From Selection | VD01 | yes |
| ⏳ | `file.newSearchBin` | Search Bin | VD01 | yes |
| ⏳ | `file.newOfflineFile` | Offline File… | VD01 | yes |
| ⏳ | `file.newAdjustmentLayer` | Adjustment Layer… | VD01 | yes |
| ⏳ | `file.newBarsAndTone` | Bars and Tone… | VD01 | yes |
| ⏳ | `file.newBlackVideo` | Black Video… | VD01 | yes |
| ⏳ | `file.newColorMatte` | Color Matte… | VD01 | yes |
| ⏳ | `file.newCountingLeader` | Universal Counting Leader… | VD01 | yes |
| ⏳ | `file.newTransparentVideo` | Transparent Video… | VD01 | yes |
| ⏳ | `file.importDemoFootage` | Demo Footage | VD02 | yes |
| ⏳ | `file.exportInterchange` | Export Interchange | VD18 | yes |
| ⏳ | `file.exportEdl` | EDL… | VD18 | yes |
| ⏳ | `file.exportSelectionProject` | Selection as FilmCraft Project… | VD17 | yes |
| ⏳ | `file.exportAle` | Avid Log Exchange… | VD18 | yes |
| ⏳ | `file.exportOtio` | OpenTimelineIO… | VD18 | yes |
| ⏳ | `file.exportFcp7Xml` | Final Cut Pro XML… | VD18 | yes |
| ⏳ | `file.exportFcpxml` | FCPXML… | VD18 | yes |
| ⏳ | `file.exportAaf` | AAF… | VD18 | yes |
| ⏳ | `file.exportOmf` | OMF… | VD18 | yes |
| ⏳ | `file.importAaf` | Import AAF… | VD18 | yes |
| ⏳ | `file.open` | Open Project… | VD01 | yes |
| ⏳ | `file.close` | Close | VD01 | yes |
| ⏳ | `file.closeProject` | Close Project | VD01 | yes |
| ⏳ | `file.closeAllProjects` | Close All Projects | VD01 | yes |
| ⏳ | `file.closeAllOtherProjects` | Close All Other Projects | VD01 | yes |
| ⏳ | `file.save` | Save | VD01 | yes |
| ⏳ | `file.saveAs` | Save As… | VD01 | yes |
| ⏳ | `file.saveCopy` | Save a Copy… | VD01 | yes |
| ⏳ | `file.saveAsTemplate` | Save as Template… | VD01 | yes |
| ⏳ | `file.saveAll` | Save All | VD01 | yes |
| ⏳ | `file.revert` | Revert | VD01 | yes |
| ⏳ | `file.recover` | Recover Unsaved Changes… | VD01 | yes |
| ⏳ | `file.discardRecovery` | Discard Unsaved Changes | VD01 | yes |
| ⏳ | `file.recoveryList` | List Recoverable Sessions | VD01 | no |
| ⏳ | `file.autoSaveNow` | Auto Save Now | VD01 | yes |
| ⏳ | `file.autoSaveStatus` | Auto Save Status | VD01 | no |
| ⏳ | `file.listAutoSaves` | Browse Auto-Saves | VD01 | no |
| ⏳ | `file.exportMedia` | Media… | VD17 | yes |
| ⏳ | `file.exportGraphicsTemplate` | Motion Graphics Template… | VD17 | yes |
| ⏳ | `file.replaceFonts` | Replace Fonts in Projects… | VD01 | yes |
| ⏳ | `file.importFromMediaBrowser` | Import from Media Browser | VD02 | yes |
| ⏳ | `file.import` | Import… | VD02 | yes |
| ⏳ | `file.importImageSequence` | Import Image Sequence… | VD02 | yes |
| ⏳ | `file.mediaPropertiesFile` | File… | VD02 | no |
| ⏳ | `file.mediaProperties` | Selection… | VD02 | no |
| ⏳ | `file.projectSettings.general` | General… | VD01 | yes |
| ⏳ | `file.projectSettings.scratchDisks` | Scratch Disks… | VD01 | yes |
| ⏳ | `file.projectManager` | Project Manager… | VD01 | no |
| ⏳ | `file.exportFrame` | Export Frame | VD17 | yes |
| ⏳ | `file.templates` | List Project Templates | VD01 | no |
| ⏳ | `file.newProjectFromTemplate` | New Project from Template | VD01 | yes |
| ⏳ | `file.reveal` | Reveal in Finder | VD01 | no |

### fonts (1)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `fonts.list` | List Fonts | VD20 | no |

### graphics (82)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `graphics.newText` | Text | VD12 | yes |
| ⏳ | `graphics.newShape` | Shape | VD12 | yes |
| ⏳ | `graphics.setText` | Edit Text | VD12 | yes |
| ⏳ | `graphics.set` | Set Graphic Properties | VD12 | yes |
| ⏳ | `graphics.setTextType` | Text Layer Type | VD12 | yes |
| ⏳ | `graphics.selectLayer` | Select Graphic Layer | VD12 | yes |
| ⏳ | `graphics.deleteLayer` | Delete Graphic Layer | VD12 | yes |
| ⏳ | `graphics.arrangeLayer` | Arrange Graphic Layer | VD12 | yes |
| ⏳ | `graphics.align` | Align Layers | VD12 | yes |
| ⏳ | `graphics.distribute` | Distribute Layers | VD12 | yes |
| ⏳ | `graphics.list` | List Graphic Layers | VD12 | no |
| ⏳ | `graphics.newVerticalText` | Vertical Text | VD12 | yes |
| ⏳ | `graphics.newRectangle` | Rectangle | VD12 | yes |
| ⏳ | `graphics.newEllipse` | Ellipse | VD12 | yes |
| ⏳ | `graphics.newPolygon` | Polygon | VD12 | yes |
| ⏳ | `graphics.newFromFile` | From file… | VD12 | yes |
| ⏳ | `graphics.alignFrame.left` | Left | VD12 | yes |
| ⏳ | `graphics.alignFrame.hcenter` | Center Horizontally | VD12 | yes |
| ⏳ | `graphics.alignFrame.right` | Right | VD12 | yes |
| ⏳ | `graphics.alignFrame.top` | Top | VD12 | yes |
| ⏳ | `graphics.alignFrame.vcenter` | Center Vertically | VD12 | yes |
| ⏳ | `graphics.alignFrame.bottom` | Bottom | VD12 | yes |
| ⏳ | `graphics.alignGroup.left` | Left | VD12 | yes |
| ⏳ | `graphics.alignGroup.hcenter` | Center Horizontally | VD12 | yes |
| ⏳ | `graphics.alignGroup.right` | Right | VD12 | yes |
| ⏳ | `graphics.alignGroup.top` | Top | VD12 | yes |
| ⏳ | `graphics.alignGroup.vcenter` | Center Vertically | VD12 | yes |
| ⏳ | `graphics.alignGroup.bottom` | Bottom | VD12 | yes |
| ⏳ | `graphics.alignSelection.left` | Left | VD12 | yes |
| ⏳ | `graphics.alignSelection.hcenter` | Center Horizontally | VD12 | yes |
| ⏳ | `graphics.alignSelection.right` | Right | VD12 | yes |
| ⏳ | `graphics.alignSelection.top` | Top | VD12 | yes |
| ⏳ | `graphics.alignSelection.vcenter` | Center Vertically | VD12 | yes |
| ⏳ | `graphics.alignSelection.bottom` | Bottom | VD12 | yes |
| ⏳ | `graphics.distributeVertically` | Distribute Vertically | VD12 | yes |
| ⏳ | `graphics.distributeSpaceVertically` | Distribute Space Vertically | VD12 | yes |
| ⏳ | `graphics.distributeHorizontally` | Distribute Horizontally | VD12 | yes |
| ⏳ | `graphics.distributeSpaceHorizontally` | Distribute Space Horizontally | VD12 | yes |
| ⏳ | `graphics.bringToFront` | Bring to Front | VD12 | yes |
| ⏳ | `graphics.bringForward` | Bring Forward | VD12 | yes |
| ⏳ | `graphics.sendBackward` | Send Backward | VD12 | yes |
| ⏳ | `graphics.sendToBack` | Send to Back | VD12 | yes |
| ⏳ | `graphics.selectNextGraphic` | Select Next Graphic | VD12 | yes |
| ⏳ | `graphics.selectPreviousGraphic` | Select Previous Graphic | VD12 | yes |
| ⏳ | `graphics.selectNextLayer` | Select Next Layer | VD12 | yes |
| ⏳ | `graphics.selectPreviousLayer` | Select Previous Layer | VD12 | yes |
| ⏳ | `graphics.resetAllParameters` | Reset All Parameters | VD12 | yes |
| ⏳ | `graphics.resetDuration` | Reset Duration | VD12 | yes |
| ⏳ | `graphics.template.list` | List Graphics Templates | VD12 | no |
| ⏳ | `graphics.template.apply` | Apply Graphics Template | VD12 | yes |
| ⏳ | `graphics.template.export` | Export As Motion Graphics Template… | VD12 | yes |
| ⏳ | `graphics.template.install` | Install Motion Graphics Template… | VD12 | yes |
| ⏳ | `graphics.template.remove` | Remove Graphics Template | VD12 | yes |
| ⏳ | `graphics.template.set` | Set Template Property | VD12 | yes |
| ⏳ | `graphics.template.controls` | List Template Properties | VD12 | no |
| ⏳ | `graphics.template.thumbnail` | Graphics Template Thumbnail | VD12 | no |
| ⏳ | `graphics.setRoll` | Roll/Crawl Options | VD12 | yes |
| ⏳ | `graphics.setResponsiveTime` | Responsive Design - Time | VD12 | yes |
| ⏳ | `graphics.pin` | Responsive Design - Position | VD12 | yes |
| ⏳ | `graphics.setCharStyle` | Character Style | VD12 | yes |
| ⏳ | `graphics.upgradeCaption` | Upgrade Caption to Graphic | VD12 | yes |
| ⏳ | `graphics.upgradeToSourceGraphic` | Upgrade to Source Graphic | VD12 | yes |
| ⏳ | `graphics.fonts.used` | List Fonts Used | VD12 | no |
| ⏳ | `graphics.fontSizeUp` | Increase Font Size by One Unit | VD12 | yes |
| ⏳ | `graphics.fontSizeDown` | Decrease Font Size by One Unit | VD12 | yes |
| ⏳ | `graphics.fontSizeUp5` | Increase Font Size by Five Units | VD12 | yes |
| ⏳ | `graphics.fontSizeDown5` | Decrease Font Size by Five Units | VD12 | yes |
| ⏳ | `graphics.leadingUp` | Increase Leading by One Unit | VD12 | yes |
| ⏳ | `graphics.leadingDown` | Decrease Leading by One Unit | VD12 | yes |
| ⏳ | `graphics.leadingUp5` | Increase Leading by Five Units | VD12 | yes |
| ⏳ | `graphics.leadingDown5` | Decrease Leading by Five Units | VD12 | yes |
| ⏳ | `graphics.alignTextLeft` | Left align text | VD12 | yes |
| ⏳ | `graphics.alignTextCenter` | Center align text | VD12 | yes |
| ⏳ | `graphics.alignTextRight` | Right align text | VD12 | yes |
| ⏳ | `graphics.nudgeLeft` | Nudge Selected Object to left by one | VD12 | yes |
| ⏳ | `graphics.nudgeRight` | Nudge Selected Object to right by one | VD12 | yes |
| ⏳ | `graphics.nudgeUp` | Nudge Selected Object up by one | VD12 | yes |
| ⏳ | `graphics.nudgeDown` | Nudge Selected Object down by one | VD12 | yes |
| ⏳ | `graphics.nudgeLeft5` | Nudge Selected Object to left by five | VD12 | yes |
| ⏳ | `graphics.nudgeRight5` | Nudge Selected Object to right by five | VD12 | yes |
| ⏳ | `graphics.nudgeUp5` | Nudge Selected Object up by five | VD12 | yes |
| ⏳ | `graphics.nudgeDown5` | Nudge Selected Object down by five | VD12 | yes |

### help (1)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `help.systemReport` | System Compatibility Report | VD20 | no |

### history (3)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `history.deleteRedoable` | Delete Redoable Actions | VD01 | yes |
| ⏳ | `history.clear` | Clear History | VD01 | yes |
| ⏳ | `history.list` | List History | VD01 | no |

### jobs (2)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `jobs.list` | List Jobs | VD17 | no |
| ⏳ | `jobs.cancel` | Cancel Job | VD17 | yes |

### labels (4)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `labels.presets` | Label Color Presets | VD20 | no |
| ⏳ | `labels.importPreset` | Import Label Color Preset | VD20 | yes |
| ⏳ | `labels.exportPreset` | Export Label Color Preset | VD20 | yes |
| ⏳ | `labels.deletePreset` | Delete Label Color Preset | VD20 | yes |

### lumetri (7)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `lumetri.presets` | List Lumetri Presets | VD10 | no |
| ⏳ | `lumetri.applyPreset` | Apply Lumetri Preset | VD10 | yes |
| ⏳ | `lumetri.presetThumbnails` | Lumetri Preset Thumbnails | VD10 | no |
| ⏳ | `lumetri.setInputLut` | Set Input LUT | VD10 | yes |
| ⏳ | `lumetri.setLook` | Set Creative Look | VD10 | yes |
| ⏳ | `lumetri.applyMatch` | Apply Match | VD10 | yes |
| ⏳ | `lumetri.setSection` | Toggle Lumetri Section | VD10 | yes |

### lut (4)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `lut.import` | Import LUT… | VD10 | yes |
| ⏳ | `lut.list` | List LUTs | VD10 | no |
| ⏳ | `lut.remove` | Remove LUT | VD10 | yes |
| ⏳ | `lut.export` | Export LUT | VD10 | no |

### markers (32)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `markers.markIn` | Mark In | VD14 | yes |
| ⏳ | `markers.markOut` | Mark Out | VD14 | yes |
| ⏳ | `markers.markClip` | Mark Clip | VD14 | yes |
| ⏳ | `markers.markSelection` | Mark Selection | VD14 | yes |
| ⏳ | `markers.markSplitVideoIn` | Video In | VD14 | yes |
| ⏳ | `markers.markSplitVideoOut` | Video Out | VD14 | yes |
| ⏳ | `markers.markSplitAudioIn` | Audio In | VD14 | yes |
| ⏳ | `markers.markSplitAudioOut` | Audio Out | VD14 | yes |
| ⏳ | `markers.goToIn` | Go to In | VD14 | yes |
| ⏳ | `markers.goToOut` | Go to Out | VD14 | yes |
| ⏳ | `markers.goToSplitVideoIn` | Video In | VD14 | yes |
| ⏳ | `markers.goToSplitVideoOut` | Video Out | VD14 | yes |
| ⏳ | `markers.goToSplitAudioIn` | Audio In | VD14 | yes |
| ⏳ | `markers.goToSplitAudioOut` | Audio Out | VD14 | yes |
| ⏳ | `markers.clearIn` | Clear In | VD14 | yes |
| ⏳ | `markers.clearOut` | Clear Out | VD14 | yes |
| ⏳ | `markers.clearInOut` | Clear In and Out | VD14 | yes |
| ⏳ | `markers.add` | Add Marker | VD14 | yes |
| ⏳ | `markers.addRange` | Add Range Marker | VD14 | yes |
| ⏳ | `markers.addRangeInOut` | Add Range Marker to In and Out | VD14 | yes |
| ⏳ | `markers.goNext` | Go to Next Marker | VD14 | yes |
| ⏳ | `markers.goPrev` | Go to Previous Marker | VD14 | yes |
| ⏳ | `markers.clearCurrent` | Clear Selected Marker | VD14 | yes |
| ⏳ | `markers.exportCsv` | Export Markers as CSV… | VD14 | yes |
| ⏳ | `markers.clearAll` | Clear Markers | VD14 | yes |
| ⏳ | `markers.showAllMarkerColors` | Show All Marker Colors | VD14 | yes |
| ⏳ | `markers.filterColors` | Marker Colour Filter | VD14 | yes |
| ⏳ | `markers.edit` | Edit Marker… | VD14 | yes |
| ⏳ | `markers.addChapter` | Add Chapter Marker… | VD14 | yes |
| ⏳ | `markers.addFlashCue` | Add Flash Cue Marker… | VD14 | yes |
| ⏳ | `markers.rippleSequenceMarkers` | Ripple Sequence Markers | VD14 | yes |
| ⏳ | `markers.copyPasteIncludesSequenceMarkers` | Copy Paste Includes Sequence Markers | VD14 | yes |

### masks (12)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `masks.add` | Create Mask | VD13 | yes |
| ⏳ | `masks.remove` | Delete Mask | VD13 | yes |
| ⏳ | `masks.set` | Change Mask | VD13 | yes |
| ⏳ | `masks.moveVertex` | Move Mask Vertex | VD13 | yes |
| ⏳ | `masks.translate` | Move Mask | VD13 | yes |
| ⏳ | `masks.addVertex` | Add Mask Vertex | VD13 | yes |
| ⏳ | `masks.removeVertex` | Delete Mask Vertex | VD13 | yes |
| ⏳ | `masks.track` | Track Selected Mask | VD13 | yes |
| ⏳ | `masks.toggleVertexSmooth` | Convert Mask Vertex | VD13 | yes |
| ⏳ | `masks.roundCorners` | Round Mask Corners | VD13 | yes |
| ⏳ | `masks.select` | Select Mask | VD13 | no |
| ⏳ | `masks.list` | List Masks | VD13 | no |

### media (17)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `media.colorInfo` | Media Colour Info | VD15 | no |
| ⏳ | `media.findMissing` | Find Missing Media | VD15 | no |
| ⏳ | `media.status` | Media Status | VD15 | no |
| ⏳ | `media.linkMedia` | Link Media… | VD15 | no |
| ⏳ | `media.relink` | Relink Media | VD15 | yes |
| ⏳ | `media.refreshChanged` | Refresh Changed Media | VD15 | yes |
| ⏳ | `media.replaceFootage` | Replace Footage… | VD15 | yes |
| ⏳ | `media.autoRelink` | Relink Moved Media | VD15 | yes |
| ⏳ | `media.search` | Search for Media | VD15 | no |
| ⏳ | `media.makeOffline` | Make Offline… | VD15 | yes |
| ⏳ | `media.offlineAll` | Offline All | VD15 | no |
| ⏳ | `media.createProxies` | Create Proxies… | VD15 | yes |
| ⏳ | `media.attachProxies` | Attach Proxies… | VD15 | yes |
| ⏳ | `media.detachProxies` | Detach Proxies | VD15 | yes |
| ⏳ | `media.reconnectFullRes` | Reconnect Full Resolution Media… | VD15 | yes |
| ⏳ | `media.toggleProxies` | Toggle Proxies | VD15 | no |
| ⏳ | `media.proxyPresets` | Proxy Presets | VD15 | no |

### mediaBrowser (10)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `mediaBrowser.roots` | Media Browser Locations | VD15 | no |
| ⏳ | `mediaBrowser.list` | List Directory | VD15 | no |
| ⏳ | `mediaBrowser.navigate` | Go to Directory | VD15 | yes |
| ⏳ | `mediaBrowser.select` | Select Files | VD15 | yes |
| ⏳ | `mediaBrowser.favorite` | Add to Favorites | VD15 | yes |
| ⏳ | `mediaBrowser.clearRecent` | Clear Recent Directories | VD15 | yes |
| ⏳ | `mediaBrowser.settings` | Media Browser Settings | VD15 | yes |
| ⏳ | `mediaBrowser.import` | Import | VD15 | yes |
| ⏳ | `mediaBrowser.openInSource` | Open In Source Monitor | VD15 | yes |
| ⏳ | `mediaBrowser.probe` | Media File Properties | VD15 | no |

### mediaCache (2)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `mediaCache.info` | Media Cache Info | VD15 | no |
| ⏳ | `mediaCache.clean` | Delete Media Cache Files | VD15 | yes |

### metadata (2)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `metadata.get` | Get Metadata | VD20 | no |
| ⏳ | `metadata.set` | Edit Metadata | VD20 | yes |

### mixer (20)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `mixer.addSubmix` | Add Audio Submix Track | VD07 | yes |
| ⏳ | `mixer.inspect` | Inspect Audio Track Mixer | VD07 | no |
| ⏳ | `mixer.setStrip` | Track Mixer Settings | VD07 | yes |
| ⏳ | `mixer.setValue` | Set Mixer Control | VD07 | yes |
| ⏳ | `mixer.touch` | Touch Mixer Control | VD07 | no |
| ⏳ | `mixer.release` | Release Mixer Control | VD07 | yes |
| ⏳ | `mixer.recordStart` | Start Automation Pass | VD07 | no |
| ⏳ | `mixer.recordStop` | Write Automation | VD07 | yes |
| ⏳ | `mixer.deleteSubmix` | Delete Submix Track | VD07 | yes |
| ⏳ | `mixer.addInsert` | Add Track Effect | VD07 | yes |
| ⏳ | `mixer.removeInsert` | Remove Track Effect | VD07 | yes |
| ⏳ | `mixer.setInsert` | Track Effect Settings | VD07 | yes |
| ⏳ | `mixer.addSend` | Add Send | VD07 | yes |
| ⏳ | `mixer.setSend` | Send Settings | VD07 | yes |
| ⏳ | `mixer.removeSend` | Remove Send | VD07 | yes |
| ⏳ | `mixer.setKeyframe` | Add Track Keyframe | VD07 | yes |
| ⏳ | `mixer.deleteKeyframe` | Delete Track Keyframe | VD07 | yes |
| ⏳ | `mixer.moveKeyframe` | Move Track Keyframe | VD07 | yes |
| ⏳ | `mixer.clearLane` | Clear Track Keyframes | VD07 | yes |
| ⏳ | `mixer.writeAutomation` | Write Automation Points | VD07 | yes |

### multicam (35)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `multicam.switchAngle` | Switch Multi-Camera Angle | VD16 | yes |
| ⏳ | `multicam.recordStart` | Start Multi-Camera Recording | VD16 | no |
| ⏳ | `multicam.cut` | Cut to Camera | VD16 | yes |
| ⏳ | `multicam.recordStop` | Stop Multi-Camera Recording | VD16 | yes |
| ⏳ | `multicam.audioFollowsVideo` | Multi-Camera Audio Follows Video | VD16 | yes |
| ⏳ | `multicam.editCameras` | Edit Cameras… | VD16 | yes |
| ⏳ | `multicam.cutToCamera` | Cut to Camera | VD16 | yes |
| ⏳ | `multicam.gridLayout` | Multi-Camera Layout | VD16 | yes |
| ⏳ | `multicam.page` | Multi-Camera Page | VD16 | yes |
| ⏳ | `multicam.nextPage` | Next Multi-Camera Page | VD16 | yes |
| ⏳ | `multicam.prevPage` | Previous Multi-Camera Page | VD16 | yes |
| ⏳ | `multicam.selectionTopDown` | Multi-Camera Selection Top Down | VD16 | yes |
| ⏳ | `multicam.showPreviewMonitor` | Show Multi-Camera Preview Monitor | VD16 | yes |
| ⏳ | `multicam.autoAdjustQuality` | Auto-Adjust Multi-Camera Playback Quality | VD16 | yes |
| ⏳ | `multicam.transmitView` | Transmit Multi-Camera View | VD16 | yes |
| ⏳ | `multicam.grid` | Multi-Camera Grid | VD16 | no |
| ⏳ | `multicam.inspect` | Inspect Multi-Camera | VD16 | no |
| ⏳ | `multicam.selectCamera1` | Select Camera 1 | VD16 | yes |
| ⏳ | `multicam.cutToCamera1` | Cut to Camera 1 | VD16 | yes |
| ⏳ | `multicam.selectCamera2` | Select Camera 2 | VD16 | yes |
| ⏳ | `multicam.cutToCamera2` | Cut to Camera 2 | VD16 | yes |
| ⏳ | `multicam.selectCamera3` | Select Camera 3 | VD16 | yes |
| ⏳ | `multicam.cutToCamera3` | Cut to Camera 3 | VD16 | yes |
| ⏳ | `multicam.selectCamera4` | Select Camera 4 | VD16 | yes |
| ⏳ | `multicam.cutToCamera4` | Cut to Camera 4 | VD16 | yes |
| ⏳ | `multicam.selectCamera5` | Select Camera 5 | VD16 | yes |
| ⏳ | `multicam.cutToCamera5` | Cut to Camera 5 | VD16 | yes |
| ⏳ | `multicam.selectCamera6` | Select Camera 6 | VD16 | yes |
| ⏳ | `multicam.cutToCamera6` | Cut to Camera 6 | VD16 | yes |
| ⏳ | `multicam.selectCamera7` | Select Camera 7 | VD16 | yes |
| ⏳ | `multicam.cutToCamera7` | Cut to Camera 7 | VD16 | yes |
| ⏳ | `multicam.selectCamera8` | Select Camera 8 | VD16 | yes |
| ⏳ | `multicam.cutToCamera8` | Cut to Camera 8 | VD16 | yes |
| ⏳ | `multicam.selectCamera9` | Select Camera 9 | VD16 | yes |
| ⏳ | `multicam.cutToCamera9` | Cut to Camera 9 | VD16 | yes |

### perf (1)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `perf.stats` | Performance Statistics | VD20 | no |

### playhead (14)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `playhead.set` | Set Playhead | VD06 | yes |
| ⏳ | `playhead.step` | Step Frames | VD06 | yes |
| ⏳ | `playhead.stepForward` | Step Forward One Frame | VD06 | yes |
| ⏳ | `playhead.stepBack` | Step Back One Frame | VD06 | yes |
| ⏳ | `playhead.stepForward5` | Step Forward Five Frames | VD06 | yes |
| ⏳ | `playhead.stepBack5` | Step Back Five Frames | VD06 | yes |
| ⏳ | `playhead.nextEdit` | Go to Next Edit Point | VD06 | yes |
| ⏳ | `playhead.prevEdit` | Go to Previous Edit Point | VD06 | yes |
| ⏳ | `playhead.start` | Go to Sequence Start | VD06 | yes |
| ⏳ | `playhead.end` | Go to Sequence End | VD06 | yes |
| ⏳ | `playhead.nextEditAnyTrack` | Go to Next Edit Point on Any Track | VD06 | yes |
| ⏳ | `playhead.prevEditAnyTrack` | Go to Previous Edit Point on Any Track | VD06 | yes |
| ⏳ | `playhead.selectedClipStart` | Go to Selected Clip Start | VD06 | yes |
| ⏳ | `playhead.selectedClipEnd` | Go to Selected Clip End | VD06 | yes |

### prefs (4)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `prefs.get` | Get Preferences | VD20 | no |
| ⏳ | `prefs.set` | Set Preferences | VD20 | yes |
| ⏳ | `prefs.reset` | Reset Preferences | VD20 | yes |
| ⏳ | `prefs.schema` | Settings Schema | VD20 | no |

### presets (7)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `presets.list` | List Effect Presets | VD10 | no |
| ⏳ | `presets.save` | Save Preset | VD10 | yes |
| ⏳ | `presets.apply` | Apply Preset | VD10 | yes |
| ⏳ | `presets.delete` | Delete Preset | VD10 | yes |
| ⏳ | `presets.rename` | Rename Preset | VD10 | yes |
| ⏳ | `presets.export` | Export Presets | VD10 | no |
| ⏳ | `presets.import` | Import Presets | VD10 | yes |

### project (40)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `project.matteColor` | Color Matte Color… | VD01 | yes |
| ⏳ | `project.select` | Select Project Items | VD01 | yes |
| ⏳ | `project.delete` | Clear | VD01 | yes |
| ⏳ | `project.moveToBin` | Move to Bin | VD14 | yes |
| ⏳ | `project.setMarks` | Set Source In/Out | VD01 | yes |
| ⏳ | `project.inspect` | Inspect Project | VD01 | no |
| ⏳ | `project.ingestSettings` | Ingest Settings… | VD01 | yes |
| ⏳ | `project.notes` | Get Project Notes | VD01 | no |
| ⏳ | `project.setNotes` | Edit Project Notes | VD01 | yes |
| ⏳ | `project.view.get` | Project Panel View | VD14 | no |
| ⏳ | `project.view.set` | Set Project Panel View | VD14 | yes |
| ⏳ | `project.columns.list` | List Project Columns | VD14 | no |
| ⏳ | `project.columns.set` | Metadata Display | VD14 | yes |
| ⏳ | `project.columns.resize` | Resize Column | VD14 | yes |
| ⏳ | `project.sort` | Sort Project Items | VD01 | yes |
| ⏳ | `project.items` | List Project Panel Rows | VD01 | no |
| ⏳ | `project.viewPreset.list` | List View Presets | VD14 | no |
| ⏳ | `project.viewPreset.save` | Save Current View Preset | VD14 | yes |
| ⏳ | `project.viewPreset.saveAs` | Save As New View Preset | VD14 | yes |
| ⏳ | `project.viewPreset.restore` | Restore View Preset | VD14 | yes |
| ⏳ | `project.viewPreset.rename` | Rename View Preset | VD14 | yes |
| ⏳ | `project.viewPreset.delete` | Delete View Preset | VD14 | yes |
| ⏳ | `project.freeform.layout` | Freeform Layout | VD14 | no |
| ⏳ | `project.freeform.move` | Move Clip Cards | VD14 | yes |
| ⏳ | `project.freeform.resize` | Clip Size | VD14 | yes |
| ⏳ | `project.freeform.alignToGrid` | Align to Grid | VD14 | yes |
| ⏳ | `project.freeform.reset` | Reset to Grid | VD14 | yes |
| ⏳ | `project.freeform.stack` | Stack Clips | VD14 | yes |
| ⏳ | `project.freeform.unstack` | Unstack Clips | VD14 | yes |
| ⏳ | `project.freeform.saveArrangement` | Save Arrangement | VD14 | yes |
| ⏳ | `project.freeform.restoreArrangement` | Restore Arrangement | VD14 | yes |
| ⏳ | `project.freeform.deleteArrangement` | Delete Arrangement | VD14 | yes |
| ⏳ | `project.freeform.arrangements` | List Arrangements | VD14 | no |
| ⏳ | `project.freeform.options` | Freeform View Options… | VD14 | yes |
| ⏳ | `project.renameBin` | Rename Bin | VD14 | yes |
| ⏳ | `project.selectAll` | Select All Project Items | VD01 | yes |
| ⏳ | `project.deselectAll` | Deselect All Project Items | VD01 | yes |
| ⏳ | `project.searchBinItems` | Search Bin Contents | VD14 | no |
| ⏳ | `project.editSearchBin` | Edit Search Bin | VD14 | yes |
| ⏳ | `project.deleteSearchBin` | Delete Search Bin | VD14 | yes |

### scopes (1)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `scopes.read` | Read Lumetri Scopes | VD10 | no |

### sequence (51)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `sequence.revealInProject` | Reveal Sequence in Project | VD16 | yes |
| ⏳ | `sequence.open` | Open in Timeline | VD16 | yes |
| ⏳ | `sequence.close` | Close Sequence | VD16 | yes |
| ⏳ | `sequence.closeOthers` | Close Other Timeline Panels | VD16 | yes |
| ⏳ | `sequence.moveTab` | Move Sequence Tab | VD16 | yes |
| ⏳ | `sequence.settings` | Sequence Settings… | VD04 | yes |
| ⏳ | `sequence.renderEffectsInToOut` | Render Effects In to Out | VD06 | yes |
| ⏳ | `sequence.renderInToOut` | Render In to Out | VD06 | yes |
| ⏳ | `sequence.renderSelection` | Render Selection | VD06 | yes |
| ⏳ | `sequence.renderAudio` | Render Audio | VD06 | yes |
| ⏳ | `sequence.deleteRenderFiles` | Delete Render Files | VD06 | yes |
| ⏳ | `sequence.deleteRenderFilesInToOut` | Delete Render Files In to Out | VD06 | yes |
| ⏳ | `sequence.matchFrame` | Match Frame | VD06 | yes |
| ⏳ | `sequence.reverseMatchFrame` | Reverse Match Frame | VD06 | yes |
| ⏳ | `sequence.addEdit` | Add Edit | VD05 | yes |
| ⏳ | `sequence.addEditAllTracks` | Add Edit to All Tracks | VD04 | yes |
| ⏳ | `sequence.applyVideoTransition` | Apply Video Transition | VD11 | yes |
| 🟡 | `sequence.applyAudioTransition` | Isolated clip-edge audio fade with staged full-mix audition; no crossfade or device proof yet | VD11 | yes |
| ⏳ | `sequence.lift` | Lift | VD05 | yes |
| ⏳ | `sequence.extract` | Extract | VD05 | yes |
| ⏳ | `sequence.closeGap` | Close Gap | VD05 | yes |
| ⏳ | `sequence.goToNextGap` | Next in Sequence | VD05 | yes |
| ⏳ | `sequence.goToPrevGap` | Previous in Sequence | VD05 | yes |
| ⏳ | `sequence.goToNextGapInTrack` | Next in Track | VD05 | yes |
| ⏳ | `sequence.goToPrevGapInTrack` | Previous in Track | VD05 | yes |
| ⏳ | `sequence.snap` | Snap in Timeline | VD04 | yes |
| ⏳ | `sequence.linkedSelection` | Linked Selection | VD04 | yes |
| ⏳ | `sequence.selectionFollowsPlayhead` | Selection Follows Playhead | VD04 | yes |
| ⏳ | `sequence.showThroughEdits` | Show Through Edits | VD05 | yes |
| ⏳ | `sequence.normalizeMixTrack` | Normalize Mix Track… | VD07 | yes |
| ⏳ | `sequence.makeSubsequence` | Make Subsequence | VD16 | yes |
| ⏳ | `sequence.transcribe` | Transcribe Sequence… | VD19 | yes |
| ⏳ | `sequence.simplify` | Simplify Sequence… | VD05 | yes |
| ⏳ | `sequence.addTracks` | Add Tracks… | VD04 | yes |
| ⏳ | `sequence.deleteTracks` | Delete Tracks… | VD04 | yes |
| ⏳ | `sequence.colorSettings` | Color Management… | VD13 | yes |
| ⏳ | `sequence.setTransition` | Edit Transition Settings | VD11 | yes |
| ⏳ | `sequence.removeTransition` | Clear Transition | VD11 | yes |
| ⏳ | `sequence.showDuplicateFrameMarkers` | Show Duplicate Frame Markers | VD14 | yes |
| ⏳ | `sequence.duplicateFrames` | List Duplicate Frames | VD16 | no |
| ⏳ | `sequence.joinThroughEdits` | Join Through Edits | VD05 | yes |
| ⏳ | `sequence.throughEdits` | List Through Edits | VD05 | no |
| ⏳ | `sequence.nestSequences` | Insert and overwrite sequences as nests or individual clips | VD16 | yes |
| ⏳ | `sequence.deleteTrack` | Delete Track | VD16 | yes |
| ⏳ | `sequence.renderBar` | Render Bar | VD06 | no |
| ⏳ | `sequence.workAreaBar` | Work Area Bar | VD14 | yes |
| ⏳ | `sequence.setWorkAreaIn` | Set Work Area Bar In Point | VD14 | yes |
| ⏳ | `sequence.setWorkAreaOut` | Set Work Area Bar Out Point | VD14 | yes |
| ⏳ | `sequence.setWorkArea` | Set Work Area | VD14 | yes |
| ⏳ | `sequence.inspect` | Inspect Sequence | VD04 | no |
| ⏳ | `sequence.revealNested` | Reveal Nested Sequence | VD16 | yes |

### shortcuts (16)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `shortcuts.list` | List Keyboard Shortcuts | VD20 | no |
| ⏳ | `shortcuts.get` | Get Shortcuts of a Command | VD20 | no |
| ⏳ | `shortcuts.set` | Assign Shortcut | VD20 | yes |
| ⏳ | `shortcuts.clear` | Clear Shortcut | VD20 | yes |
| ⏳ | `shortcuts.undo` | Undo Shortcut Change | VD20 | yes |
| ⏳ | `shortcuts.redo` | Redo Shortcut Change | VD20 | yes |
| ⏳ | `shortcuts.conflicts` | Shortcut Conflicts | VD20 | no |
| ⏳ | `shortcuts.forKey` | Shortcuts on a Key | VD20 | no |
| ⏳ | `shortcuts.resolve` | Resolve Shortcut | VD20 | no |
| ⏳ | `shortcuts.presets` | Keyboard Shortcut Presets | VD20 | no |
| ⏳ | `shortcuts.loadPreset` | Load Shortcut Preset | VD20 | yes |
| ⏳ | `shortcuts.savePreset` | Save Shortcut Preset As | VD20 | yes |
| ⏳ | `shortcuts.deletePreset` | Delete Shortcut Preset | VD20 | yes |
| ⏳ | `shortcuts.export` | Export Keyboard Shortcuts | VD20 | yes |
| ⏳ | `shortcuts.import` | Import Keyboard Shortcuts | VD20 | yes |
| ⏳ | `shortcuts.audit` | Shortcut Audit | VD20 | no |

### source (7)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `source.open` | Open in Source Monitor | VD06 | yes |
| ⏳ | `source.close` | Close | VD06 | yes |
| ⏳ | `source.closeAll` | Close All | VD06 | yes |
| ⏳ | `source.setPlayhead` | Set Source Playhead | VD06 | yes |
| ⏳ | `source.inspect` | Inspect Source Monitor | VD06 | no |
| ⏳ | `source.insert` | Insert | VD06 | yes |
| ⏳ | `source.overwrite` | Overwrite | VD06 | yes |

### state (1)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `state.inspect` | Inspect Editor State | VD20 | no |

### timeline (56)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `timeline.place` | Place Clip | VD05 | yes |
| ⏳ | `timeline.select` | Select Clips | VD04 | yes |
| ⏳ | `timeline.selectGap` | Select Gap | VD04 | yes |
| ⏳ | `timeline.move` | Move Clips | VD05 | yes |
| ⏳ | `timeline.trim` | Trim Edit | VD05 | yes |
| 🟡 | `timeline.roll` | Narrow rolling-edit implementation compiled in the opt-in D3 APK; output and device behavior unverified | VD05 | yes |
| ⏳ | `timeline.slip` | Slip | VD05 | yes |
| ⏳ | `timeline.slide` | Slide | VD05 | yes |
| ⏳ | `timeline.rateStretch` | Rate Stretch | VD05 | yes |
| ⏳ | `timeline.razor` | Razor | VD05 | yes |
| 🟡 | `timeline.setTrack` | Track Settings | VD04 | yes |
| ⏳ | `timeline.setTargeting` | Track Targeting | VD05 | yes |
| ⏳ | `timeline.selectClipAtPlayhead` | Select Clip at Playhead | VD04 | yes |
| ⏳ | `timeline.selectNextClip` | Select Next Clip | VD04 | yes |
| ⏳ | `timeline.selectPrevClip` | Select Previous Clip | VD04 | yes |
| ⏳ | `timeline.nudgeLeft` | Nudge Clip Selection Left One Frame | VD05 | yes |
| ⏳ | `timeline.nudgeRight` | Nudge Clip Selection Right One Frame | VD05 | yes |
| ⏳ | `timeline.nudgeLeft5` | Nudge Clip Selection Left Five Frames | VD05 | yes |
| ⏳ | `timeline.nudgeRight5` | Nudge Clip Selection Right Five Frames | VD05 | yes |
| ⏳ | `timeline.nudgeUp` | Nudge Clip Selection Up | VD05 | yes |
| ⏳ | `timeline.nudgeDown` | Nudge Clip Selection Down | VD05 | yes |
| ⏳ | `timeline.slipLeft` | Slip Clip Selection Left One Frame | VD05 | yes |
| ⏳ | `timeline.slipRight` | Slip Clip Selection Right One Frame | VD05 | yes |
| ⏳ | `timeline.slipLeft5` | Slip Clip Selection Left Five Frames | VD05 | yes |
| ⏳ | `timeline.slipRight5` | Slip Clip Selection Right Five Frames | VD05 | yes |
| ⏳ | `timeline.slideLeft` | Slide Clip Selection Left One Frame | VD05 | yes |
| ⏳ | `timeline.slideRight` | Slide Clip Selection Right One Frame | VD05 | yes |
| ⏳ | `timeline.slideLeft5` | Slide Clip Selection Left Five Frames | VD05 | yes |
| ⏳ | `timeline.slideRight5` | Slide Clip Selection Right Five Frames | VD05 | yes |
| ⏳ | `timeline.toggleAllVideoTargets` | Toggle All Video Targets | VD05 | yes |
| ⏳ | `timeline.toggleAllAudioTargets` | Toggle All Audio Targets | VD05 | yes |
| ⏳ | `timeline.toggleAllSourceVideo` | Toggle All Source Video | VD05 | yes |
| ⏳ | `timeline.toggleAllSourceAudio` | Toggle All Source Audio | VD05 | yes |
| ⏳ | `timeline.moveVideoTargetsUp` | Move All Video Targets Up | VD05 | yes |
| ⏳ | `timeline.moveVideoTargetsDown` | Move All Video Targets Down | VD05 | yes |
| ⏳ | `timeline.moveAudioTargetsUp` | Move All Audio Targets Up | VD05 | yes |
| ⏳ | `timeline.moveAudioTargetsDown` | Move All Audio Targets Down | VD05 | yes |
| ⏳ | `timeline.toggleMuteTargetedAudio` | Toggle Mute for All Targeted Audio Tracks | VD05 | yes |
| ⏳ | `timeline.toggleSoloTargetedAudio` | Toggle Solo for All Targeted Audio Tracks | VD05 | yes |
| ⏳ | `timeline.toggleOutputTargetedVideo` | Toggle Track Output for All Targeted Video Tracks | VD05 | yes |
| ⏳ | `timeline.toggleTargetV1` | Toggle Target Video 1 | VD05 | yes |
| ⏳ | `timeline.toggleTargetV2` | Toggle Target Video 2 | VD05 | yes |
| ⏳ | `timeline.toggleTargetV3` | Toggle Target Video 3 | VD05 | yes |
| ⏳ | `timeline.toggleTargetV4` | Toggle Target Video 4 | VD05 | yes |
| ⏳ | `timeline.toggleTargetV5` | Toggle Target Video 5 | VD05 | yes |
| ⏳ | `timeline.toggleTargetV6` | Toggle Target Video 6 | VD05 | yes |
| ⏳ | `timeline.toggleTargetV7` | Toggle Target Video 7 | VD05 | yes |
| ⏳ | `timeline.toggleTargetV8` | Toggle Target Video 8 | VD05 | yes |
| ⏳ | `timeline.toggleTargetA1` | Toggle Target Audio 1 | VD05 | yes |
| ⏳ | `timeline.toggleTargetA2` | Toggle Target Audio 2 | VD05 | yes |
| ⏳ | `timeline.toggleTargetA3` | Toggle Target Audio 3 | VD05 | yes |
| ⏳ | `timeline.toggleTargetA4` | Toggle Target Audio 4 | VD05 | yes |
| ⏳ | `timeline.toggleTargetA5` | Toggle Target Audio 5 | VD05 | yes |
| ⏳ | `timeline.toggleTargetA6` | Toggle Target Audio 6 | VD05 | yes |
| ⏳ | `timeline.toggleTargetA7` | Toggle Target Audio 7 | VD05 | yes |
| ⏳ | `timeline.toggleTargetA8` | Toggle Target Audio 8 | VD05 | yes |

### transcript (14)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `transcript.generate` | Transcribe… | VD19 | yes |
| ⏳ | `transcript.set` | Import Transcript | VD19 | yes |
| ⏳ | `transcript.delete` | Delete Transcript | VD19 | yes |
| ⏳ | `transcript.inspect` | Inspect Transcript | VD19 | no |
| ⏳ | `transcript.search` | Search Transcript | VD19 | no |
| ⏳ | `transcript.models` | List Speech Models | VD19 | no |
| ⏳ | `transcript.downloadModel` | Download Speech Model | VD19 | yes |
| ⏳ | `transcript.select` | Mark Selected Text | VD19 | yes |
| ⏳ | `transcript.extract` | Extract Selected Text | VD19 | yes |
| ⏳ | `transcript.lift` | Lift Selected Text | VD19 | yes |
| ⏳ | `transcript.renameSpeaker` | Rename Speaker… | VD19 | yes |
| ⏳ | `transcript.removePauses` | Remove Pauses | VD19 | yes |
| ⏳ | `transcript.removeFillers` | Remove Filler Words | VD19 | yes |
| ⏳ | `transcript.createCaptions` | Create Captions from Transcript… | VD19 | yes |

### trim (24)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `trim.edit` | Trim Edit | VD05 | yes |
| ⏳ | `trim.applyDefaultTransition` | Apply Default Transitions to Selection | VD11 | yes |
| ⏳ | `trim.selectEditPoint` | Select Edit Point | VD05 | yes |
| ⏳ | `trim.selectNearest` | Select Nearest Edit Point | VD05 | yes |
| ⏳ | `trim.clear` | Clear Edit Point Selection | VD05 | yes |
| ⏳ | `trim.toggleType` | Toggle Trim Type | VD05 | yes |
| ⏳ | `trim.backward` | Trim Backward | VD05 | yes |
| ⏳ | `trim.forward` | Trim Forward | VD05 | yes |
| ⏳ | `trim.backwardMany` | Trim Backward Many | VD05 | yes |
| ⏳ | `trim.forwardMany` | Trim Forward Many | VD05 | yes |
| ⏳ | `trim.shuttle` | Dynamic Trim (Shuttle) | VD05 | yes |
| ⏳ | `trim.shuttleStop` | Dynamic Trim Stop | VD05 | yes |
| ⏳ | `trim.cancelDynamic` | Cancel Dynamic Trim | VD05 | yes |
| ⏳ | `trim.playAround` | Play Around Edit | VD05 | yes |
| ⏳ | `trim.tick` | Advance Trim Playback | VD05 | no |
| ⏳ | `trim.monitor` | Trim Monitor State | VD05 | no |
| ⏳ | `trim.nudge` | Trim by Frames | VD05 | yes |
| ⏳ | `trim.extendToPlayhead` | Extend Selected Edit to Playhead | VD05 | yes |
| ⏳ | `trim.ripplePrevious` | Ripple Trim Previous Edit to Playhead | VD05 | yes |
| ⏳ | `trim.rippleNext` | Ripple Trim Next Edit to Playhead | VD05 | yes |
| ⏳ | `trim.previous` | Trim Previous Edit to Playhead | VD05 | yes |
| ⏳ | `trim.next` | Trim Next Edit to Playhead | VD05 | yes |
| ⏳ | `trim.extendPreviousEdit` | Extend Previous Edit To Playhead | VD05 | yes |
| ⏳ | `trim.extendNextEdit` | Extend Next Edit To Playhead | VD05 | yes |

### tts (7)

| Done | Native ID | Registry label | Packet | Journal metadata |
|---|---|---|---|---|
| ⏳ | `tts.voices` | List Narration Voices | VD19 | no |
| ⏳ | `tts.preview` | Preview Narration | VD19 | no |
| ⏳ | `tts.create` | New Narration | VD19 | yes |
| ⏳ | `tts.edit` | Edit Narration | VD19 | yes |
| ⏳ | `tts.inspect` | Inspect Narration | VD19 | no |
| ⏳ | `tts.render` | Synthesize Narration | VD19 | no |
| ⏳ | `tts.downloadVoices` | Download Natural Voices | VD19 | no |
