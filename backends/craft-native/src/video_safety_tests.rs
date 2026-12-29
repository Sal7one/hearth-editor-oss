use super::*;
use tempfile::TempDir;

fn fixture(root: &Path) -> (Arc<VideoSession>, std::path::PathBuf) {
    let path = root.join("fixture.png");
    std::fs::write(&path, include_bytes!("../../../tests/fixtures/chart.png")).unwrap();
    let session=VideoSession::new(root.to_string_lossy().into_owned()).unwrap();
    session.open(path.to_string_lossy().into_owned()).unwrap();
    (session,path)
}

#[test]
fn inspection_reports_video_frame_hold_without_writing_or_mutating_project() {
    let root = TempDir::new().unwrap();
    let (session, _) = fixture(root.path());
    let file = root.path().join("project.fcproj");
    let before = std::fs::read(&file).unwrap();
    let first: Value = serde_json::from_str(&session.inspect()).unwrap();
    assert_eq!(first["sequence"]["video"][0]["items"][0]["frameHold"], false);
    {
        let mut state = lock(&session.state);
        let id = state.state.active_sequence.unwrap();
        let item = &mut Arc::make_mut(&mut state.project).sequence_mut(id).unwrap().video_tracks[0].items[0];
        item.frame_hold = Some(Tick(1));
    }
    let held: Value = serde_json::from_str(&session.inspect()).unwrap();
    assert_eq!(held["sequence"]["video"][0]["items"][0]["frameHold"], true);
    assert_eq!(std::fs::read(file).unwrap(), before);
    assert_eq!(held, serde_json::from_str::<Value>(&session.inspect()).unwrap());
}

#[test]
fn inspection_reports_transition_parameter_animation_without_mutating_or_writing() {
    use filmcraft_engine::project::{find_effect, Keyframe, ParamValue, Transition, TransitionAlign, TransitionId};
    let root = TempDir::new().unwrap();
    let (session, _) = fixture(root.path());
    let file = root.path().join("project.fcproj");
    let before = std::fs::read(&file).unwrap();
    {
        let mut state = lock(&session.state);
        let id = state.state.active_sequence.unwrap();
        let track = &mut Arc::make_mut(&mut state.project).sequence_mut(id).unwrap().video_tracks[0];
        let clip = track.items[0].id;
        let mut effect = find_effect("push").unwrap().instance();
        effect.params.get_mut("direction").unwrap().keyframes.push(Keyframe::new(Tick(0), ParamValue::Choice(1)));
        track.transitions.push(Transition { id: TransitionId(777), effect, start: Tick(0), duration: Tick(1),
            from: None, to: Some(clip), align: TransitionAlign::StartAtCut, reverse: false });
    }
    let inspected: Value = serde_json::from_str(&session.inspect()).unwrap();
    let transition = &inspected["sequence"]["video"][0]["transitions"][0];
    assert_eq!(transition["id"], 777);
    assert_eq!(transition["hearthParamKeyframes"]["direction"], 1);
    assert_eq!(transition["params"]["direction"], json!({"Choice":3}));
    assert_eq!(std::fs::read(file).unwrap(), before);
    assert_eq!(inspected, serde_json::from_str::<Value>(&session.inspect()).unwrap());
}

#[test]
fn missing_media_is_not_silently_previewed_as_a_valid_frame() {
    let root=TempDir::new().unwrap();
    let (session,asset)=fixture(root.path());
    assert!(session.frame(0,128).is_ok());
    std::fs::remove_file(asset).unwrap();
    // A fresh session cannot rely on an in-memory cached source.
    let reopened=VideoSession::new(root.path().to_string_lossy().into_owned()).unwrap();
    let err=reopened.frame(0,128).unwrap_err().to_string();
    assert!(err.contains("missing or unsupported"),"{err}");
}

#[test]
fn generic_commands_cannot_use_unscoped_files_or_network() {
    let root=TempDir::new().unwrap();let (session,_)=fixture(root.path());
    let outside=root.path().parent().unwrap().join("hearth-video-safety-must-not-exist.csv");
    let sentinel=root.path().join("project.fcproj");let original=std::fs::read(&sentinel).unwrap();
    let commands=[
        ("markers.exportCsv",json!({"path":outside})),
        ("media.relink",json!({"item":1,"path":sentinel})),
        ("export.quick",json!({"path":sentinel})),
        ("media.makeOffline",json!({"items":[1],"deleteFiles":true})),
        ("transcript.downloadModel",json!({})),
    ];
    let catalog:Value=serde_json::from_str(&session.commands()).unwrap();
    for (id,params) in commands {
        let entry=catalog.as_array().unwrap().iter().find(|c|c["id"]==id).unwrap();
        assert_eq!(entry["enabled"],false,"{id}");
        assert_eq!(entry["previewable"],false,"{id}");
        assert!(session.execute(id.into(),params.to_string()).is_err(),"{id}");
        let base:Value=serde_json::from_str(&session.inspect()).unwrap();
        let revision=base["revision"].as_u64().unwrap();
        let edits=json!([{"id":id,"params":params}]).to_string();
        assert!(session.preview(edits.clone(),revision,0,64).is_err(),"{id}");
        assert!(session.apply(edits,revision).is_err(),"{id}");
    }
    assert!(!outside.exists());assert_eq!(std::fs::read(sentinel).unwrap(),original);
    // `path` is a geometry value for masks; it must not be confused with a filename.
    assert!(video_command_allowed("masks.add"));
    assert!(video_command_allowed("timeline.razor"));
}

#[test]
fn export_rejects_all_multi_file_forms_before_writing() {
    let root=TempDir::new().unwrap();let (session,_)=fixture(root.path());
    let folder=root.path().join("exports");std::fs::create_dir(&folder).unwrap();
    let cases=[
        json!({"format":"png"}),
        json!({"format":"mxf-opatom"}),
        json!({"format":"h264","captionSidecar":"srt"}),
        json!({"format":"h264","settings":{"caption_sidecar":"srt"}}),
        json!({"format":"h264","settings":{"captionSidecar":"vtt"}}),
        json!({"settings":{"format":"png"}}),
        json!({"preset":"PNG Sequence"}),
        json!({"preset":"MXF OP-Atom DNxHR (Avid)"}),
    ];
    for (index,options) in cases.into_iter().enumerate() {
        let output=folder.join(format!("blocked-{index}.mp4"));
        let error=session.export(output.to_string_lossy().into_owned(),options.to_string()).unwrap_err().to_string();
        // Upstream currently refuses the snake_case key itself; the other spellings must
        // reach our resolved-settings guard, including a preset-selected multi-file format.
        assert!(error.contains("multiple files") || (index==3 && error.contains("unknown key")),"{index}: {error}");
        assert!(!output.exists());
    }
    assert_eq!(std::fs::read_dir(folder).unwrap().count(),0);
    let document=root.path().join("project.fcproj");let original=std::fs::read(&document).unwrap();
    assert!(session.export(document.to_string_lossy().into_owned(),json!({"format":"h264"}).to_string()).is_err());
    assert_eq!(std::fs::read(document).unwrap(),original);
}

#[test]
fn export_start_classifies_proven_pre_worker_failures() {
    let root=TempDir::new().unwrap();let (session,_)=fixture(root.path());
    let folder=root.path().join("exports");std::fs::create_dir(&folder).unwrap();
    for (name,options) in [
        ("invalid.mp4", "[]".to_string()),
        ("wrong.mp4", json!({"format":"png","wait":true}).to_string()),
        ("wrong-extension.mov", json!({"format":"h264"}).to_string()),
    ] {
        let output=folder.join(name);
        let response:Value=serde_json::from_str(&session.start_export(output.to_string_lossy().into_owned(),options)).unwrap();
        assert_eq!(response["version"],1);
        assert_eq!(response["state"],"rejected");
        assert!(response["message"].as_str().is_some_and(|value|!value.is_empty()));
        assert!(!output.exists());
    }
    assert_eq!(std::fs::read_dir(folder).unwrap().count(),0);
}

#[test]
fn export_resolver_reports_real_container_and_refuses_unsafe_filenames() {
    let root=TempDir::new().unwrap();
    let (session,_)=fixture(root.path());
    let folder=root.path().join("exports");std::fs::create_dir(&folder).unwrap();
    let cases=[
        (json!({"format":"h264"}), "mp4", "video/mp4"),
        (json!({"format":"h264","settings":{"multiplexer":"mov"}}), "mov", "video/quicktime"),
        (json!({"format":"aac"}), "m4a", "audio/mp4"),
        (json!({"format":"aac","outputExtension":"aac"}), "aac", "audio/aac"),
        (json!({"format":"aiff"}), "aif", "audio/aiff"),
    ];
    for (options, extension, mime) in cases {
        let resolved:Value=serde_json::from_str(&session.resolve_export(options.to_string()).unwrap()).unwrap();
        assert_eq!(resolved["extension"],extension,"{options}");
        assert_eq!(resolved["mimeType"],mime,"{options}");
        // The engine otherwise appends/replaces extensions and may write a different file.
        let wrong=folder.join("wrong.unexpected");
        let err=session.export(wrong.to_string_lossy().into_owned(),options.to_string()).unwrap_err().to_string();
        assert!(err.contains("staged export filename"),"{err}");
    }
    assert!(session.resolve_export(json!({"format":"h264","outputExtension":"mov"}).to_string()).is_err());
    assert!(session.resolve_export(json!({"format":"png"}).to_string()).is_err());
    assert!(session.resolve_export("[]".into()).is_err());
    assert!(session.resolve_export(json!({"outputExtension":false}).to_string()).is_err());
    assert_eq!(std::fs::read_dir(folder).unwrap().count(),0);
}

#[cfg(unix)]
#[test]
fn export_refuses_a_dangling_staging_symlink() {
    let root=TempDir::new().unwrap();let (session,_)=fixture(root.path());
    let folder=root.path().join("exports");std::fs::create_dir(&folder).unwrap();
    let outside=TempDir::new().unwrap();
    let victim=outside.path().join("must-not-be-created.mp4");
    let link=folder.join("movie.mp4");
    std::os::unix::fs::symlink(&victim,&link).unwrap();
    let err=session.export(link.to_string_lossy().into_owned(),json!({"format":"h264"}).to_string()).unwrap_err().to_string();
    assert!(err.contains("symbolic link"),"{err}");
    assert!(!victim.exists());
}

#[test]
fn export_resolved_wav_writes_the_requested_single_file() {
    let root=TempDir::new().unwrap();let (session,_)=fixture(root.path());
    let folder=root.path().join("exports");std::fs::create_dir(&folder).unwrap();
    let options=json!({"format":"wav","wait":true}).to_string();
    let resolved:Value=serde_json::from_str(&session.resolve_export(options.clone()).unwrap()).unwrap();
    let target=folder.join(format!("clip.{}",resolved["extension"].as_str().unwrap()));
    let result:Value=serde_json::from_str(&session.export(target.to_string_lossy().into_owned(),options).unwrap()).unwrap();
    assert_eq!(std::fs::canonicalize(result["path"].as_str().unwrap()).unwrap(),std::fs::canonicalize(&target).unwrap());
    let bytes=std::fs::read(&target).unwrap();
    assert!(bytes.len()>44 && &bytes[..4]==b"RIFF" && &bytes[8..12]==b"WAVE");
    assert_eq!(std::fs::read_dir(folder).unwrap().count(),1);
}

#[test]
fn video_opacity_preview_apply_and_reopen_use_the_same_native_frame() {
    let root = TempDir::new().unwrap();
    let (session, _) = fixture(root.path());
    let before: Value = serde_json::from_str(&session.inspect()).unwrap();
    let revision = before["revision"].as_u64().unwrap();
    let clip = before["sequence"]["video"][0]["items"][0]["clip"].as_u64().unwrap();
    let original = session.frame(0, 64).unwrap();
    let changes = json!([{
        "id": "effects.setParam",
        "params": {"clip": clip, "effect": "opacity", "param": "opacity", "value": 50}
    }]).to_string();
    let preview = session.preview(changes.clone(), revision, 0, 64).unwrap();
    assert_ne!(preview.bytes, original.bytes, "opacity must change the frame");
    assert_eq!(session.frame(0, 64).unwrap().bytes, original.bytes, "preview must not commit");
    session.apply(changes, revision).unwrap();
    assert_eq!(session.frame(0, 64).unwrap().bytes, preview.bytes);
    let reopened = VideoSession::new(root.path().to_string_lossy().into_owned()).unwrap();
    assert_eq!(reopened.frame(0, 64).unwrap().bytes, preview.bytes);
}

#[test]
fn video_opacity_fade_group_previews_without_commit_then_survives_reopen() {
    let root = TempDir::new().unwrap();
    let (session, _) = fixture(root.path());
    let before: Value = serde_json::from_str(&session.inspect()).unwrap();
    let revision = before["revision"].as_u64().unwrap();
    let item = &before["sequence"]["video"][0]["items"][0];
    let clip = item["clip"].as_u64().unwrap();
    let start = item["start"].as_i64().unwrap();
    let duration = item["duration"].as_i64().unwrap();
    let rate = &before["sequence"]["settings"]["frame_rate"];
    let frame = 254_016_000_000_i64 * rate["den"].as_i64().unwrap() / rate["num"].as_i64().unwrap();
    assert!(duration >= frame * 3);
    let last = start + duration - frame;
    let midpoint = start + frame * ((duration / frame - 1) / 2);
    assert!(midpoint > start && midpoint < last);
    let original = session.frame(midpoint, 64).unwrap().bytes;
    let file = std::fs::read(root.path().join("project.fcproj")).unwrap();
    let changes = json!([
        {"id":"effects.setParam","params":{"clip":clip,"effect":"opacity","param":"opacity","time":start,"value":0,"keyframe":true}},
        {"id":"effects.setParam","params":{"clip":clip,"effect":"opacity","param":"opacity","time":last,"value":100,"keyframe":true}}
    ]).to_string();
    let preview = session.preview(changes.clone(), revision, midpoint, 64).unwrap().bytes;
    assert_ne!(preview, original);
    assert_eq!(session.frame(midpoint, 64).unwrap().bytes, original);
    assert_eq!(std::fs::read(root.path().join("project.fcproj")).unwrap(), file);
    session.apply(changes, revision).unwrap();
    assert_eq!(session.frame(midpoint, 64).unwrap().bytes, preview);
    let reopened = VideoSession::new(root.path().to_string_lossy().into_owned()).unwrap();
    assert_eq!(reopened.frame(midpoint, 64).unwrap().bytes, preview);
}

#[test]
fn zoom_keyframes_preview_as_one_group_preserving_rotation_animation() {
    let root = TempDir::new().unwrap();
    let (session, _) = fixture(root.path());
    let initial: Value = serde_json::from_str(&session.inspect()).unwrap();
    let item = &initial["sequence"]["video"][0]["items"][0];
    let clip = item["clip"].as_u64().unwrap();
    let start = item["start"].as_i64().unwrap();
    session.execute("effects.setParam".into(), json!({"clip":clip,"effect":"motion","param":"rotation","time":start,"value":15,"keyframe":true}).to_string()).unwrap();
    let before: Value = serde_json::from_str(&session.inspect()).unwrap();
    let revision = before["revision"].as_u64().unwrap();
    let item = &before["sequence"]["video"][0]["items"][0];
    let duration = item["duration"].as_i64().unwrap();
    let rate = &before["sequence"]["settings"]["frame_rate"];
    let frame = 254_016_000_000_i64 * rate["den"].as_i64().unwrap() / rate["num"].as_i64().unwrap();
    assert!(duration >= frame * 3);
    let last = start + duration - frame;
    let midpoint = start + frame * ((duration / frame - 1) / 2);
    let changes = json!([
        {"id":"effects.setParam","params":{"clip":clip,"effect":"motion","param":"scale","time":start,"value":100,"keyframe":true}},
        {"id":"effects.setParam","params":{"clip":clip,"effect":"motion","param":"scale","time":last,"value":150,"keyframe":true}}
    ]).to_string();
    let original = session.frame(midpoint, 64).unwrap().bytes;
    let preview = session.preview(changes.clone(), revision, midpoint, 64).unwrap().bytes;
    assert_ne!(preview, original);
    assert_eq!(session.frame(midpoint, 64).unwrap().bytes, original);
    session.apply(changes, revision).unwrap();
    assert_eq!(session.frame(midpoint, 64).unwrap().bytes, preview);
    let after: Value = serde_json::from_str(&session.inspect()).unwrap();
    let motion = after["sequence"]["video"][0]["items"][0]["effects"].as_array().unwrap().iter()
        .find(|e| e["effect"] == "motion").unwrap();
    assert_eq!(motion["params"]["rotation"]["keyframes"], 1);
    assert_eq!(motion["params"]["scale"]["keyframes"], 2);
    let reopened = VideoSession::new(root.path().to_string_lossy().into_owned()).unwrap();
    assert_eq!(reopened.frame(midpoint, 64).unwrap().bytes, preview);
}

#[test]
fn styled_title_is_one_reviewed_undoable_group_and_survives_reopen() {
    let root = TempDir::new().unwrap();
    let (session, _) = fixture(root.path());
    let before: Value = serde_json::from_str(&session.inspect()).unwrap();
    let revision = before["revision"].as_u64().unwrap();
    // The sequence inherits the 64 × 48 fixture. Keep the text and its box on screen.
    let create = json!({"text":"Hello", "newClip":true, "time":0, "seconds":1.0, "track":1,
        "size":12, "font":"Inter", "fontStyle":"Bold", "position":[4,12], "box":[56,32]});
    let params = json!({"create":create, "fill":"#FF5050", "background":true});
    let changes = json!([{"id":STYLED_TITLE_DRAFT,"params":params}]).to_string();
    let original = session.frame(0, 128).unwrap().bytes;
    let disk_before = std::fs::read(root.path().join("project.fcproj")).unwrap();
    let preview = session.preview(changes.clone(), revision, 0, 128).unwrap().bytes;
    assert_ne!(preview, original);
    assert_eq!(session.frame(0, 128).unwrap().bytes, original);
    assert_eq!(std::fs::read(root.path().join("project.fcproj")).unwrap(), disk_before);
    session.apply(changes, revision).unwrap();
    assert_eq!(session.frame(0, 128).unwrap().bytes, preview);
    let reopened = VideoSession::new(root.path().to_string_lossy().into_owned()).unwrap();
    assert_eq!(reopened.frame(0, 128).unwrap().bytes, preview);
    session.execute("edit.undo".into(), "{}".into()).unwrap();
    assert_eq!(session.frame(0, 128).unwrap().bytes, original);
}

#[test]
fn styled_title_rejects_unreviewed_parameters_and_direct_execution() {
    let root = TempDir::new().unwrap();
    let (session, _) = fixture(root.path());
    let before: Value = serde_json::from_str(&session.inspect()).unwrap();
    let revision = before["revision"].as_u64().unwrap();
    let create = json!({"text":"Hello", "newClip":true, "time":0, "seconds":1.0, "track":1,
        "size":40, "font":"Inter", "fontStyle":"Regular", "position":[20,80]});
    let valid = json!({"create":create, "fill":"#FFFFFF", "background":true});
    assert!(session.execute(STYLED_TITLE_DRAFT.into(), valid.to_string()).is_err());
    let mut extra = valid.clone(); extra["create"]["clip"] = json!(1);
    let invalid = json!([{"id":STYLED_TITLE_DRAFT,"params":extra}]).to_string();
    assert!(session.preview(invalid.clone(), revision, 0, 64).is_err());
    assert!(session.apply(invalid, revision).is_err());
    let mixed = json!([{"id":STYLED_TITLE_DRAFT,"params":valid},{"id":"effects.apply","params":{}}]).to_string();
    assert!(session.preview(mixed, revision, 0, 64).is_err());
    assert_eq!(before, serde_json::from_str::<Value>(&session.inspect()).unwrap());
}

#[test]
fn video_speed_preview_does_not_commit_and_apply_survives_reopen() {
    let root = TempDir::new().unwrap();
    let (session, _) = fixture(root.path());
    let before: Value = serde_json::from_str(&session.inspect()).unwrap();
    let revision = before["revision"].as_u64().unwrap();
    let clip = before["sequence"]["video"][0]["items"][0]["clip"].as_u64().unwrap();
    let original_file = std::fs::read(root.path().join("project.fcproj")).unwrap();
    let changes = json!([{
        "id": "clip.speedDuration",
        "params": {"clips": [clip], "speed": 200, "reverse": false, "ripple": false}
    }]).to_string();
    session.preview(changes.clone(), revision, 0, 64).unwrap();
    assert_eq!(std::fs::read(root.path().join("project.fcproj")).unwrap(), original_file);
    session.apply(changes, revision).unwrap();
    let after: Value = serde_json::from_str(&session.inspect()).unwrap();
    let changed = &after["sequence"]["video"][0]["items"][0];
    assert_eq!(changed["speed"].as_f64(), Some(2.0));
    assert!(changed["duration"].as_i64().unwrap() < before["sequence"]["video"][0]["items"][0]["duration"].as_i64().unwrap());
    let reopened = VideoSession::new(root.path().to_string_lossy().into_owned()).unwrap();
    let reopened_view: Value = serde_json::from_str(&reopened.inspect()).unwrap();
    assert_eq!(reopened_view["sequence"]["video"][0]["items"][0]["speed"].as_f64(), Some(2.0));
}

#[test]
fn video_multiple_clip_parameters_preview_as_one_group_and_undo_together() {
    let root = TempDir::new().unwrap();
    let (session, _) = fixture(root.path());
    let before: Value = serde_json::from_str(&session.inspect()).unwrap();
    let revision = before["revision"].as_u64().unwrap();
    let clip = before["sequence"]["video"][0]["items"][0]["clip"].as_u64().unwrap();
    let original = session.frame(0, 64).unwrap().bytes;
    let changes = json!([
        {"id":"effects.setParam","params":{"clip":clip,"effect":"opacity","param":"opacity","value":60}},
        {"id":"effects.setParam","params":{"clip":clip,"effect":"motion","param":"rotation","value":20}},
        {"id":"effects.setParam","params":{"clip":clip,"effect":"motion","param":"scale","value":75}},
        {"id":"effects.setParam","params":{"clip":clip,"effect":"motion","param":"position","value":[4,4]}}
    ]).to_string();
    let preview = session.preview(changes.clone(), revision, 0, 64).unwrap().bytes;
    assert_ne!(preview, original);
    assert_eq!(session.frame(0, 64).unwrap().bytes, original);
    session.apply(changes, revision).unwrap();
    assert_eq!(session.frame(0, 64).unwrap().bytes, preview);
    let reopened = VideoSession::new(root.path().to_string_lossy().into_owned()).unwrap();
    assert_eq!(reopened.frame(0, 64).unwrap().bytes, preview);
    session.execute("edit.undo".into(), "{}".into()).unwrap();
    assert_eq!(session.frame(0, 64).unwrap().bytes, original);
}
