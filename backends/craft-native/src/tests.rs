use super::*;
use tempfile::TempDir;

fn photo(root:&Path)->Arc<PhotoSession> {
    let session=PhotoSession::new(root.to_string_lossy().into_owned()).unwrap();
    session.create(json!({"width":32,"height":24,"background":"white"}).to_string()).unwrap();session
}
fn revision(session:&PhotoSession)->u64 {serde_json::from_str::<Value>(&session.inspect().unwrap()).unwrap()["revision"].as_u64().unwrap()}

#[test]
fn photo_preview_never_changes_saved_document_or_revision() {
    let folder=TempDir::new().unwrap();let session=photo(folder.path());
    let original=std::fs::read(folder.path().join("document.pcraft")).unwrap();let revision=revision(&session);
    let before=session.frame(64).unwrap().bytes;
    let draft=session.preview(json!([{"id":"image.adjustments.invert","params":{}}]).to_string(),revision,64).unwrap();
    assert_ne!(draft.bytes,before);assert_eq!(session.frame(64).unwrap().bytes,before);
    assert_eq!(std::fs::read(folder.path().join("document.pcraft")).unwrap(),original);
    assert_eq!(revision,super::tests::revision(&session));
}

#[test]
fn photo_grouped_apply_undo_failure_stale_and_reopen() {
    let folder=TempDir::new().unwrap();let session=photo(folder.path());let revision=revision(&session);
    let before=session.frame(64).unwrap().bytes;
    let changes=json!([{"id":"image.adjustments.invert","params":{}},{"id":"image.crop","params":{"x":0,"y":0,"width":16,"height":24}}]).to_string();
    session.apply(changes.clone(),revision).unwrap();
    assert!(session.apply(changes,revision).is_err());
    session.execute("edit.undo".into(),"{}".into()).unwrap();
    assert_eq!(session.frame(64).unwrap().bytes,before,"one Undo must remove the entire group");
    session.execute("edit.redo".into(),"{}".into()).unwrap();
    let after=session.frame(64).unwrap().bytes;
    let reopened=PhotoSession::new(folder.path().to_string_lossy().into_owned()).unwrap();
    assert_eq!(reopened.frame(64).unwrap().bytes,after);
    let revision=super::tests::revision(&session);let saved=std::fs::read(folder.path().join("document.pcraft")).unwrap();
    assert!(session.apply(json!([{"id":"image.adjustments.invert","params":{}},{"id":"does.not.exist","params":{}}]).to_string(),revision).is_err());
    assert_eq!(session.frame(64).unwrap().bytes,after);assert_eq!(std::fs::read(folder.path().join("document.pcraft")).unwrap(),saved);
}

#[test]
fn preview_refuses_external_side_effects_and_paths_escape() {
    let folder=TempDir::new().unwrap();let session=photo(folder.path());let revision=revision(&session);
    assert!(session.preview(json!([{"id":"file.save","params":{"path":"outside"}}]).to_string(),revision,64).is_err());
    assert!(session.export("../escape.png".into(),"png".into(),"{}".into()).is_err());
}

#[test]
fn full_command_registries_are_exposed() {
    let folder=TempDir::new().unwrap();let p=PhotoSession::new(folder.path().join("photo").to_string_lossy().into_owned()).unwrap();
    let v=VideoSession::new(folder.path().join("video").to_string_lossy().into_owned()).unwrap();
    assert_eq!(serde_json::from_str::<Value>(&p.commands()).unwrap().as_array().unwrap().len(),photocraft_engine::command_specs().len());
    assert_eq!(serde_json::from_str::<Value>(&v.commands()).unwrap().as_array().unwrap().len(),filmcraft_engine::command_specs().len());
}

#[test]
fn photo_combined_filter_preview_matches_one_grouped_commit() {
    let folder = TempDir::new().unwrap();
    let session = photo(folder.path());
    let base = revision(&session);
    let original = session.frame(64).unwrap().bytes;
    // The UI composes each effect with its own native Fade command. Replaying the
    // same ordered list in preview and Apply must produce the same pixels.
    let edits = json!([
        {"id":"image.adjustments.invert","params":{}},
        {"id":"edit.fade","params":{"opacity":50,"mode":"normal"}},
        {"id":"image.adjustments.brightnessContrast","params":{"brightness":20,"contrast":0}}
    ]).to_string();
    let preview = session.preview(edits.clone(), base, 64).unwrap().bytes;
    assert_ne!(preview, original);
    assert_eq!(session.frame(64).unwrap().bytes, original);
    session.apply(edits, base).unwrap();
    assert_eq!(session.frame(64).unwrap().bytes, preview);
    session.execute("edit.undo".into(), "{}".into()).unwrap();
    assert_eq!(session.frame(64).unwrap().bytes, original);
}

#[test]
fn brush_after_filter_previews_applies_and_exports_matching_pixels() {
    let folder=TempDir::new().unwrap();let session=photo(folder.path());let base=revision(&session);
    let edits=json!([
        {"id":"filter.blur.gaussianBlur","params":{"radius":2}},
        {"id":"edit.fade","params":{"opacity":100,"mode":"normal"}},
        {"id":"paint.pencil","params":{"mode":"normal","block":false,"zoom":1,"autoErase":false,"points":[[4,5],[12,12]],"size":4}}
    ]).to_string();
    let preview=session.preview(edits.clone(),base,64).unwrap();
    session.apply(edits,base).unwrap();
    std::fs::create_dir_all(folder.path().join("exports")).unwrap();
    let output=folder.path().join("exports/edited.png");
    session.export(output.to_string_lossy().into_owned(),"png".into(),"{}".into()).unwrap();
    let preview=photocraft_codecs::decode(&preview.bytes).unwrap();
    let exported=photocraft_codecs::decode(&std::fs::read(output).unwrap()).unwrap();
    assert_eq!((preview.width(),preview.height()),(exported.width(),exported.height()));
    let a=preview.layout().channels();let b=exported.layout().channels();assert!(a>=3&&b>=3);
    for p in 0..(preview.width()*preview.height()) as usize {for c in 0..3 {
        assert_eq!(preview.sample_normalized(p*a+c),exported.sample_normalized(p*b+c));
    }}
}

fn video(root: &Path) -> Arc<VideoSession> {
    let fixture = root.join("fixture.png");
    std::fs::write(&fixture, include_bytes!("../../../tests/fixtures/chart.png")).unwrap();
    let session = VideoSession::new(root.to_string_lossy().into_owned()).unwrap();
    session.open(fixture.to_string_lossy().into_owned()).unwrap();
    session
}

fn video_snapshot(session: &VideoSession) -> Value {
    serde_json::from_str(&session.inspect()).unwrap()
}

fn video_clip_count(snapshot: &Value) -> usize {
    snapshot["sequence"]["video"].as_array().unwrap().iter()
        .map(|track| track["items"].as_array().unwrap().len()).sum()
}

#[test]
fn video_real_mp4_edit_reopen_and_async_export() {
    const SECOND: i64 = 254_016_000_000;
    let repo = Path::new(env!("CARGO_MANIFEST_DIR")).join("../..");
    let folder = TempDir::new().unwrap();
    let root = folder.path();
    let source = root.join("clip.mp4");
    std::fs::copy(repo.join("app/src/main/assets/engine-bench/clip.mp4"), &source).unwrap();
    let session = VideoSession::new(root.to_string_lossy().into_owned()).unwrap();
    session.open(source.to_string_lossy().into_owned()).unwrap();
    let before = video_snapshot(&session);
    assert_eq!(video_clip_count(&before), 1);
    let revision = before["revision"].as_u64().unwrap();
    let clip = &before["sequence"]["video"][0]["items"][0]["clip"];
    let project = root.join("project.fcproj");
    let saved = std::fs::read(&project).unwrap();
    let early = SECOND / 2;
    let late = 2 * SECOND;
    let original = session.frame(early, 320).unwrap();
    let tail = session.frame(late, 320).unwrap();
    let commands = json!([
        {"id":"timeline.razor","params":{"clip":clip,"time":SECOND}},
        {"id":"effects.setParam","params":{"clip":clip,"effect":"opacity","param":"opacity","value":50}}
    ]).to_string();
    let preview = session.preview(commands.clone(), revision, early, 320).unwrap();
    assert_ne!(original.bytes, preview.bytes, "preview must change the first shot");
    assert_eq!(video_clip_count(&video_snapshot(&session)), 1);
    assert_eq!(std::fs::read(&project).unwrap(), saved);
    session.apply(commands, revision).unwrap();
    assert_eq!(video_clip_count(&video_snapshot(&session)), 2);
    session.execute("edit.undo".into(), "{}".into()).unwrap();
    assert_eq!(video_clip_count(&video_snapshot(&session)), 1);
    session.execute("edit.redo".into(), "{}".into()).unwrap();
    drop(session);

    let reopened = VideoSession::new(root.to_string_lossy().into_owned()).unwrap();
    assert_eq!(video_clip_count(&video_snapshot(&reopened)), 2);
    assert_eq!(reopened.frame(early, 320).unwrap().bytes, preview.bytes);
    assert_eq!(reopened.frame(late, 320).unwrap().bytes, tail.bytes);
    assert_audible(&reopened);
    assert_video_export(&reopened, root, "edited.mp4", 90);
}

#[test]
fn video_real_mp4_multi_clip_launch_export() {
    let folder = TempDir::new().unwrap();
    let root = folder.path();
    let session = VideoSession::new(root.to_string_lossy().into_owned()).unwrap();
    let paths: Vec<_> = (0..3).map(|i| {
        let source = root.join(format!("shot{i}.mp4"));
        std::fs::copy(Path::new(env!("CARGO_MANIFEST_DIR")).join("../../app/src/main/assets/engine-bench/clip.mp4"), &source).unwrap();
        source.to_string_lossy().into_owned()
    }).collect();
    session.open(paths[0].clone()).unwrap();
    session.add_media_many(paths[1..].to_vec()).unwrap();
    let before = video_snapshot(&session);
    assert_eq!(video_clip_count(&before), 3);
    // Select a camera clip just as the timeline does. The linked soundtrack
    // must follow the trim even though only the video lane is highlighted.
    let last = &before["sequence"]["video"][0]["items"][2];
    let sound = &before["sequence"]["audio"][0]["items"][2];
    let select = json!({"clips":[last["clip"]], "linked":false}).to_string();
    session.execute("timeline.select".into(), select).unwrap();
    let selected = video_snapshot(&session);
    assert_eq!(selected["sequence"]["hearthTrimPair"], json!({"video":last["clip"],"audio":sound["clip"]}));
    let trim = json!([{"id":"timeline.trim","params":{"clip":last["clip"],"edge":"out","mode":"regular","deltaFrames":-15,"linked":true}}]).to_string();
    session.execute("sequence.linkedSelection".into(), json!({"on":false}).to_string()).unwrap();
    let disabled = video_snapshot(&session);
    assert!(disabled["sequence"].get("hearthTrimPair").is_none());
    assert!(session.apply(trim.clone(), disabled["revision"].as_u64().unwrap()).is_err());
    assert_eq!(video_snapshot(&session), disabled);
    session.execute("sequence.linkedSelection".into(), json!({"on":true}).to_string()).unwrap();
    let selected = video_snapshot(&session);
    let revision = selected["revision"].as_u64().unwrap();
    session.preview(trim.clone(), revision, 8 * 254_016_000_000, 320).unwrap();
    assert_eq!(video_snapshot(&session), selected);
    session.apply(trim, revision).unwrap();
    let after = video_snapshot(&session);
    for lane in ["video", "audio"] {
        assert_eq!(after["sequence"][lane][0]["items"][2]["endFrame"], 255);
    }
    session.execute("edit.undo".into(), "{}".into()).unwrap();
    assert_eq!(video_snapshot(&session)["sequence"]["audio"][0]["items"][2]["endFrame"], 270);
    session.execute("edit.redo".into(), "{}".into()).unwrap();
    let before = video_snapshot(&session);
    let params = json!({"sequence":before["sequence"]["id"], "style":"polished",
        "beats":["Too many taps?", "Hearth Editor", "Trim by touch", "Review the cut", "Make it yours"]});
    let edits = json!([{"id":"hearth.video.brag","params":params}]).to_string();
    let revision = before["revision"].as_u64().unwrap();
    let preview = session.preview(edits.clone(), revision, 254_016_000_000, 320).unwrap();
    session.apply(edits, revision).unwrap();
    assert_eq!(video_clip_count(&video_snapshot(&session)), 8);
    assert_eq!(preview.bytes, session.frame(254_016_000_000, 320).unwrap().bytes);
    assert_video_export(&session, root, "launch.mp4", 255);
}

fn assert_audible(session: &VideoSession) {
    let pcm = session.mix(24_000, 4096).unwrap();
    assert!(pcm.chunks_exact(4).any(|b| f32::from_le_bytes(b.try_into().unwrap()).abs() > 0.001));
}

fn assert_video_export(session: &VideoSession, root: &Path, name: &str, frames: u64) {
    use std::time::{Duration, Instant};

    let options = json!({"format":"h264"}).to_string();
    let resolved: Value = serde_json::from_str(&session.resolve_export(options.clone()).unwrap()).unwrap();
    assert_eq!(resolved["mimeType"], "video/mp4");
    std::fs::create_dir_all(root.join("exports")).unwrap();
    let path = format!("exports/{name}");
    let started: Value = serde_json::from_str(&session.start_export(path.clone(), options)).unwrap();
    assert_eq!(started["state"], "started", "{started}");
    let id = started["job"].as_u64().unwrap();
    let deadline = Instant::now() + Duration::from_secs(120);
    loop {
        let jobs: Value = serde_json::from_str(&session.execute("jobs.list".into(), "{}".into()).unwrap()).unwrap();
        let job = jobs.get("jobs").unwrap_or(&jobs).as_array().unwrap().iter()
            .find(|j| j["id"] == id || j["job"] == id).expect("missing export job");
        if job["finished"] == true {
            assert_eq!(job["result"]["frames"], frames, "{job}");
            assert_eq!(job["offlineMedia"], json!([]), "{job}");
            break;
        }
        assert!(Instant::now() < deadline, "export timed out: {job}");
        std::thread::sleep(Duration::from_millis(100));
    }
    let output = root.join(path);
    let check = TempDir::new().unwrap();
    let copy = check.path().join("edited.mp4");
    std::fs::copy(&output, &copy).unwrap();
    let decoded = VideoSession::new(check.path().to_string_lossy().into_owned()).unwrap();
    decoded.open(copy.to_string_lossy().into_owned()).unwrap();
    assert_ne!(decoded.frame(127_008_000_000, 320).unwrap().bytes, decoded.frame(508_032_000_000, 320).unwrap().bytes);
    assert_audible(&decoded);
    if std::env::var_os("HEARTH_VIDEO_PROOF").is_some() {
        let destination = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../build/video-proof");
        std::fs::create_dir_all(&destination).unwrap();
        std::fs::copy(output, destination.join(name)).unwrap();
    }
}

#[test]
fn video_preview_and_grouped_cut_are_revision_checked_and_undoable() {
    let folder = TempDir::new().unwrap();
    let session = video(folder.path());
    let before = video_snapshot(&session);
    let revision = before["revision"].as_u64().unwrap();
    let duration = before["sequence"]["duration"].as_i64().unwrap();
    assert!(duration > 0);
    let before_count = video_clip_count(&before);
    assert_eq!(before_count, 1);
    let saved = std::fs::read(folder.path().join("project.fcproj")).unwrap();
    let cuts = json!([
        {"id":"timeline.razor","params":{"track":"V1","time":duration/3}},
        {"id":"timeline.razor","params":{"track":"V1","time":duration*2/3}}
    ]).to_string();
    session.preview(cuts.clone(), revision, 0, 64).unwrap();
    assert_eq!(video_clip_count(&video_snapshot(&session)), before_count);
    assert_eq!(std::fs::read(folder.path().join("project.fcproj")).unwrap(), saved);
    session.apply(cuts.clone(), revision).unwrap();
    assert_eq!(video_clip_count(&video_snapshot(&session)), 3);
    assert!(session.apply(cuts, revision).is_err(), "stale edits must be refused");
    session.execute("edit.undo".into(), "{}".into()).unwrap();
    assert_eq!(video_clip_count(&video_snapshot(&session)), 1, "one Undo removes the entire grouped edit");
    session.execute("edit.redo".into(), "{}".into()).unwrap();
    let reopened = VideoSession::new(folder.path().to_string_lossy().into_owned()).unwrap();
    assert_eq!(video_clip_count(&video_snapshot(&reopened)), 3);
}

#[test]
fn video_group_failure_keeps_project_bytes_and_timeline() {
    let folder = TempDir::new().unwrap();
    let session = video(folder.path());
    let before = video_snapshot(&session);
    let revision = before["revision"].as_u64().unwrap();
    let duration = before["sequence"]["duration"].as_i64().unwrap();
    let saved = std::fs::read(folder.path().join("project.fcproj")).unwrap();
    let edits = json!([
        {"id":"timeline.razor","params":{"track":"V1","time":duration/2}},
        {"id":"does.not.exist","params":{}}
    ]).to_string();
    assert!(session.apply(edits, revision).is_err());
    let after = video_snapshot(&session);
    assert_eq!(after["sequence"]["video"], before["sequence"]["video"]);
    assert_eq!(after["revision"], before["revision"]);
    assert_eq!(std::fs::read(folder.path().join("project.fcproj")).unwrap(), saved);
}

fn fixture_png(root:&Path,name:&str)->String {
    let path=root.join(name);
    std::fs::write(&path,include_bytes!("../../../tests/fixtures/chart.png")).unwrap();
    path.to_string_lossy().into_owned()
}

fn fixture_wav(root:&Path,name:&str)->String {
    let path=root.join(name);let sample_rate=8000u32;let samples=8000u32;let bytes=samples*2;
    let mut wav=Vec::new();wav.extend_from_slice(b"RIFF");wav.extend_from_slice(&(36+bytes).to_le_bytes());
    wav.extend_from_slice(b"WAVEfmt ");wav.extend_from_slice(&16u32.to_le_bytes());wav.extend_from_slice(&1u16.to_le_bytes());
    wav.extend_from_slice(&1u16.to_le_bytes());wav.extend_from_slice(&sample_rate.to_le_bytes());wav.extend_from_slice(&(sample_rate*2).to_le_bytes());
    wav.extend_from_slice(&2u16.to_le_bytes());wav.extend_from_slice(&16u16.to_le_bytes());wav.extend_from_slice(b"data");wav.extend_from_slice(&bytes.to_le_bytes());
    wav.resize(wav.len()+bytes as usize,0);std::fs::write(&path,wav).unwrap();path.to_string_lossy().into_owned()
}

#[test]
fn brag_product_demo_still_tap_and_soundtrack_are_editable() {
    let folder=TempDir::new().unwrap();
    let root=folder.path();
    let assets=root.join("assets");
    std::fs::create_dir(&assets).unwrap();
    let image=fixture_png(&assets,"screen.png");
    let music=fixture_wav(&assets,"music.wav");
    let session=VideoSession::new(root.to_string_lossy().into_owned()).unwrap();
    let sources=session.inspect_demo(vec![image],Some(music),false,VideoPreviewCancel::new()).unwrap();
    let params=json!({"sequence":sources.sequence,"style":"app-store","beats":["Make","One","Tap","See","Hearth"],
        "demo":{"sources":[1,1,1,1,1],"moments":[0,0,0,0,0],"accent":"#FFDD66","sound":false,"tap":[500,500]}});
    let edit=json!([{"id":"hearth.video.brag","params":params}]).to_string();
    let cues:Vec<Value>=serde_json::from_str(&session.brag_storyboard(params.to_string(),sources.revision).unwrap()).unwrap();
    let time=cues[2]["review"].as_i64().unwrap();
    let preview=session.preview(edit.clone(),sources.revision,time,320).unwrap();
    session.apply(edit,sources.revision).unwrap();
    let view=video_snapshot(&session);
    let music=&view["sequence"]["audio"][1];
    assert_eq!(music["items"][0]["durationFrames"],30);
    assert_eq!(music["transitions"].as_array().unwrap().len(),2);
    assert_eq!(view["sequence"]["video"][2]["items"].as_array().unwrap().len(),1);
    assert_eq!(session.frame(time,320).unwrap().bytes,preview.bytes);
}

#[test]
fn brag_product_demo_inspects_mixed_media_and_keeps_the_project_private_until_apply() {
    let repo = Path::new(env!("CARGO_MANIFEST_DIR")).join("../..");
    let folder = TempDir::new().unwrap();
    let root = folder.path();
    let session = VideoSession::new(root.to_string_lossy().into_owned()).unwrap();
    let assets = root.join("assets");
    std::fs::create_dir(&assets).unwrap();
    let paths: Vec<_> = [
        "tests/fixtures/portrait.png",
        "app/src/main/assets/engine-bench/clip.mp4",
        "tests/fixtures/landscape.png",
        "tests/fixtures/chart.png",
    ].iter().map(|source| {
        let file = assets.join(Path::new(source).file_name().unwrap());
        std::fs::copy(repo.join(source), &file).unwrap();
        file.to_string_lossy().into_owned()
    }).collect();
    let cancelled = VideoPreviewCancel::new();
    cancelled.cancel();
    assert!(session.inspect_demo(paths.clone(),None,true,cancelled).is_err());
    assert!(session.inspect_demo(vec!["../foreign.png".into()],None,true,VideoPreviewCancel::new()).is_err());
    let music = root.join("assets/daybreak.wav");
    std::fs::copy(Path::new(env!("CARGO_MANIFEST_DIR")).join("../../app/src/main/assets/brag/daybreak.wav"),&music).unwrap();
    let sources = session.inspect_demo(paths,Some(music.to_string_lossy().into_owned()),true,VideoPreviewCancel::new()).unwrap();
    assert_eq!(sources.movies, vec![false,true,false,false]);
    assert!(sources.sheet.starts_with(b"\x89PNG"));
    let params = json!({"sequence":sources.sequence,"style":"polished",
        "beats":["Dial in exposure", "Find the slider", "Drag the slider", "Preview before applying", "Hearth Editor"],
        "demo":{"sources":[1,2,2,1,3],"moments":[1,0,0,1,1],"tap":[490,740],"accent":"#FFB477","sound":true}});
    let edit = |p:&Value| json!([{"id":"hearth.video.brag","params":p}]).to_string();
    let before = video_snapshot(&session);
    let rev = sources.revision;
    for (key,bad) in [("sources",json!([0,1,2,3,4])),("moments",json!([0,0,0,3,0])),("tap",json!([2000,2])),("path",json!("x"))] {
        let mut p=params.clone();
        p["demo"][key]=bad;
        assert!(session.apply(edit(&p),rev).is_err());
    }
    let cues:Vec<Value>=serde_json::from_str(&session.brag_storyboard(params.to_string(),rev).unwrap()).unwrap();
    let output=Path::new(env!("CARGO_MANIFEST_DIR")).join("../../build/demo-proof");
    let proof=std::env::var_os("HEARTH_VIDEO_PROOF").is_some();
    if proof {
        std::fs::create_dir_all(&output).unwrap();
        std::fs::write(output.join("contact.png"),sources.sheet).unwrap();
    }
    let mut previews=vec![];
    for (i,cue) in cues.iter().enumerate(){
        let tick=cue["review"].as_i64().unwrap();
        let image=session.preview(edit(&params),rev,tick,640).unwrap();
        if proof {
            use photocraft_codecs::{ChannelLayout,Format,Image,encode};
            let png=Image::from_u8(image.width,image.height,ChannelLayout::Rgba,image.bytes.clone()).unwrap();
            std::fs::write(output.join(format!("scene{i}.png")),encode(&png,Format::Png,&Default::default()).unwrap()).unwrap();
        }
        previews.push((tick,image.bytes));
    }
    assert_eq!(video_snapshot(&session),before);
    assert!(!root.join("project.fcproj").exists());
    session.apply(edit(&params),rev).unwrap();
    let reopened=VideoSession::new(root.to_string_lossy().into_owned()).unwrap();
    assert_eq!(video_snapshot(&reopened)["sequence"]["video"][1]["items"].as_array().unwrap().len(),5);
    assert_audible(&reopened);
    for (tick,bytes) in previews {assert_eq!(reopened.frame(tick,640).unwrap().bytes,bytes);}
    assert!(session.apply(edit(&params),rev).is_err());
    session.execute("edit.undo".into(),"{}".into()).unwrap();
    assert_eq!(video_clip_count(&video_snapshot(&session)),0);
    if proof {
        std::fs::create_dir_all(root.join("exports")).unwrap();
        reopened.export("exports/demo.mp4".into(),json!({"format":"h264","wait":true}).to_string()).unwrap();
        std::fs::copy(root.join("exports/demo.mp4"),output.join("demo.mp4")).unwrap();
    }
}

#[test]
fn brag_portrait_and_landscape_previews_change_only_part_of_the_frame() {
    use photocraft_codecs::{ChannelLayout, Format, Image, encode};
    let examples = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../tests/fixtures");
    for (style, source) in [
        ("app-store", "portrait.png"),
        ("cinematic", "landscape.png"),
    ] {
        let dir = TempDir::new().unwrap();
        let session = VideoSession::new(dir.path().to_string_lossy().into_owned()).unwrap();
        let copy = |name: &str| {
            let path = dir.path().join(name);
            std::fs::copy(examples.join(source), &path).unwrap();
            path.to_string_lossy().into_owned()
        };
        session.open(copy("screen.png")).unwrap();
        session.add_media_many(vec![copy("second.png"), copy("third.png")]).unwrap();
        let before = video_snapshot(&session);
        let revision = before["revision"].as_u64().unwrap();
        let params = json!({"sequence":before["sequence"]["id"],"style":style,"beats":[
            "A story to tell?", "Hearth Editor", "Frame your shot", "Preview each cut", "Make it yours"]});
        let cues: Vec<Value> = serde_json::from_str(&session.brag_storyboard(params.to_string(),revision).unwrap()).unwrap();
        let changes = json!([{"id":"hearth.video.brag","params":params}]).to_string();
        for i in [1,2] {
            let tick = cues[i]["review"].as_i64().unwrap();
            let original = session.frame(tick,720).unwrap();
            let image = session.preview(changes.clone(),revision,tick,720).unwrap();
            let changed = image.bytes.chunks_exact(4).zip(original.bytes.chunks_exact(4))
                .filter(|(a,b)| a != b).count();
            assert!(changed > image.bytes.len()/800 && changed < image.bytes.len()/8);
            if std::env::var_os("HEARTH_BRAG_FRAMES").is_some() {
                let output = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../build/brag-preview");
                std::fs::create_dir_all(&output).unwrap();
                let pixels = Image::from_u8(image.width,image.height,ChannelLayout::Rgba,image.bytes).unwrap();
                let png = encode(&pixels,Format::Png,&Default::default()).unwrap();
                std::fs::write(output.join(format!("{style}-{i}.png")),png).unwrap();
            }
        }
    }
}

#[test]
fn brag_motion_storyboard_renders_five_reviewable_scenes_as_one_undo() {
    let folder = TempDir::new().unwrap();
    let session = video(folder.path());
    let short = video_snapshot(&session);
    let brief = json!({"sequence":short["sequence"]["id"],"style":"polished","beats":["A","B","C","D","E"]});
    assert!(session.brag_storyboard(brief.to_string(),short["revision"].as_u64().unwrap()).is_err());
    session.add_media_many((1..=4).map(|i| fixture_png(folder.path(), &format!("shot{i}.png"))).collect()).unwrap();
    let before = video_snapshot(&session);
    let revision = before["revision"].as_u64().unwrap();
    let params = json!({"sequence":before["sequence"]["id"],"style":"polished",
        "beats":["Busy?", "Hearth", "Edit", "Preview", "Try it"]});
    let draft = |p: &Value| json!([{"id":"hearth.video.brag","params":p}]).to_string();
    let edits = draft(&params);
    let disk = std::fs::read(folder.path().join("project.fcproj")).unwrap();
    assert!(session.execute("hearth.video.brag".into(),params.to_string()).is_err());
    assert!(session.brag_storyboard(params.to_string(),revision+1).is_err());
    for (key, val) in [("sequence",json!(123456)),("path",json!("foreign")),("style",json!("invented")),
        ("beats",json!(["short"])),("beats",json!(["","b","c","d","e"]))] {
        let mut bad = params.clone();
        bad[key] = val;
        assert!(session.preview(draft(&bad),revision,0,128).is_err());
        assert!(session.apply(draft(&bad),revision).is_err());
    }
    let mixed = json!([{"id":"hearth.video.brag","params":params},{"id":"graphics.newText","params":{}}]);
    assert!(session.apply(mixed.to_string(),revision).is_err());
    let cues: Vec<Value> = serde_json::from_str(&session.brag_storyboard(params.to_string(),revision).unwrap()).unwrap();
    assert_eq!(cues.len(),5);
    let mut pictures = vec![];
    for cue in &cues {
        let tick = cue["review"].as_i64().unwrap();
        let picture = session.preview(edits.clone(), revision, tick, 128).unwrap().bytes;
        assert_ne!(picture,session.frame(tick,128).unwrap().bytes);
        assert_ne!(picture,session.preview(edits.clone(),revision,cue["start"].as_i64().unwrap(),128).unwrap().bytes);
        pictures.push((tick,picture));
    }
    assert_eq!(video_snapshot(&session),before);
    assert_eq!(std::fs::read(folder.path().join("project.fcproj")).unwrap(),disk);
    session.apply(edits.clone(), revision).unwrap();
    assert!(session.apply(edits,revision).is_err());
    let after = video_snapshot(&session);
    assert_eq!(after["sequence"]["video"][0]["items"],before["sequence"]["video"][0]["items"]);
    assert_eq!(after["sequence"]["duration"],before["sequence"]["duration"]);
    assert_eq!(video_clip_count(&after),video_clip_count(&before)+5);
    let reopened = VideoSession::new(folder.path().to_string_lossy().into_owned()).unwrap();
    for (tick,picture) in pictures {
        assert_eq!(picture, reopened.frame(tick,128).unwrap().bytes);
    }
    session.execute("edit.undo".into(),"{}".into()).unwrap();
    assert_eq!(video_clip_count(&video_snapshot(&session)),video_clip_count(&before));
}

#[test]
fn timeline_images_use_individual_clips_and_preserve_history() {
    let folder = TempDir::new().unwrap();
    let session = video(folder.path());
    let wav = fixture_wav(folder.path(), "second-half.wav");
    let mut samples = std::fs::read(&wav).unwrap();
    for (i, frame) in samples[44 + 8000..].chunks_exact_mut(2).enumerate() {
        let amplitude: i16 = if i % 20 < 10 { 4000 } else { -4000 };
        frame.copy_from_slice(&amplitude.to_le_bytes());
    }
    std::fs::write(&wav, samples).unwrap();
    session.add_media(wav).unwrap();
    let before = video_snapshot(&session);
    let seq = &before["sequence"];
    let sequence = seq["id"].as_u64().unwrap();
    let revision = before["revision"].as_u64().unwrap();
    let video_id = seq["video"][0]["items"][0]["clip"].as_u64().unwrap();
    let audio_id = seq["audio"].as_array().unwrap().iter()
        .find_map(|track| track["items"][0]["clip"].as_u64()).unwrap();
    let token = VideoPreviewCancel::new();
    let picture = session.timeline_strip(sequence, revision, video_id, token.clone()).unwrap();
    assert_eq!((picture.width, picture.height), (3 * 64, 48));
    assert!(picture.bytes.chunks_exact(4).any(|p| p[0] > 0));
    let wave = session.timeline_strip(sequence, revision, audio_id, token.clone()).unwrap();
    assert_eq!((wave.width, wave.height), (96, 48));
    let lit = |x: usize| wave.bytes.chunks_exact(96 * 4).any(|row| row[x * 4 + 3] > 0);
    assert!(!lit(12));
    assert!(lit(80));
    assert!(session.timeline_strip(sequence, revision + 1, audio_id, token.clone()).is_err());
    assert!(session.timeline_strip(sequence + 1, revision, audio_id, token.clone()).is_err());
    assert!(session.timeline_strip(sequence, revision, u64::MAX, token.clone()).is_err());
    token.cancel();
    assert!(session.timeline_strip(sequence, revision, video_id, token).is_err());
    assert_eq!(before, video_snapshot(&session));
}

#[test]
fn video_adds_multiple_stills_after_current_clip_as_one_undo_step() {
    let folder=TempDir::new().unwrap();let session=video(folder.path());
    let before=video_snapshot(&session);let duration=before["sequence"]["duration"].as_i64().unwrap();
    session.execute("playhead.set".into(),json!({"time":duration/2}).to_string()).unwrap();
    let first=fixture_png(folder.path(),"first.png");let second=fixture_png(folder.path(),"second.png");
    session.add_media_many(vec![first,second]).unwrap();
    let after=video_snapshot(&session);let clips=after["sequence"]["video"][0]["items"].as_array().unwrap();
    assert_eq!(clips.len(),3);assert_eq!(clips[0]["start"],0);assert_eq!(clips[1]["start"],duration);
    assert_eq!(clips[2]["start"].as_i64().unwrap(),clips[1]["end"].as_i64().unwrap());
    session.execute("edit.undo".into(),"{}".into()).unwrap();assert_eq!(video_clip_count(&video_snapshot(&session)),1);
    session.execute("edit.redo".into(),"{}".into()).unwrap();
    let reopened=VideoSession::new(folder.path().to_string_lossy().into_owned()).unwrap();assert_eq!(video_clip_count(&video_snapshot(&reopened)),3);
}

#[test]
fn audio_import_uses_free_lanes_and_keeps_existing_audio() {
    let folder=TempDir::new().unwrap();let session=video(folder.path());
    let first=fixture_wav(folder.path(),"first.wav");let second=fixture_wav(folder.path(),"second.wav");
    session.add_media_many(vec![first,second]).unwrap();
    let after=video_snapshot(&session);let tracks=after["sequence"]["audio"].as_array().unwrap();
    assert!(tracks.len()>=3,"A1 stays reserved for source sound");
    assert_eq!(tracks[1]["items"].as_array().unwrap().len(),1);
    assert_eq!(tracks[2]["items"].as_array().unwrap().len(),1);
    session.execute("edit.undo".into(),"{}".into()).unwrap();
    let undo=video_snapshot(&session);let count:usize=undo["sequence"]["audio"].as_array().unwrap().iter().map(|t|t["items"].as_array().unwrap().len()).sum();
    assert_eq!(count,0);
}

#[test]
fn solo_audition_isolates_the_reviewed_track_without_mutating_the_live_mix() {
    let folder = TempDir::new().unwrap();
    let session = video(folder.path());
    let silent = fixture_wav(folder.path(), "silent.wav");
    let tone = fixture_wav(folder.path(), "tone.wav");
    let mut wav = std::fs::read(&tone).unwrap();
    for (i, sample) in wav[44..].chunks_exact_mut(2).enumerate() {
        let amplitude: i16 = if i % 20 < 10 { 4000 } else { -4000 };
        sample.copy_from_slice(&amplitude.to_le_bytes());
    }
    std::fs::write(&tone, wav).unwrap();
    session.add_media_many(vec![silent, tone]).unwrap();
    let snapshot = video_snapshot(&session);
    let tracks = snapshot["sequence"]["audio"].as_array().unwrap();
    let clip = &tracks[1]["items"][0]["clip"];
    let track = &tracks[1]["id"];
    session.execute("timeline.select".into(), json!({"clips":[clip],"linked":false}).to_string()).unwrap();
    let before = video_snapshot(&session);
    let revision = before["revision"].as_u64().unwrap();
    let solo = |track: &Value, solo: bool| json!([
        {"id":"timeline.setTrack","params":{"track":track,"solo":solo}}
    ]).to_string();
    let audible = |bytes: &[u8]| bytes.chunks_exact(4).any(|b| f32::from_le_bytes(b.try_into().unwrap()).abs() > 0.001);
    assert!(audible(&session.mix(0, 1024).unwrap()));
    assert!(session.gain_audition(solo(&tracks[2]["id"], true), revision, 0, 1024).is_err());
    assert!(session.gain_audition(solo(track, false), revision, 0, 1024).is_err());
    let draft = session.gain_audition(solo(track, true), revision, 0, 1024).unwrap();
    assert!(!audible(&draft.mix_next(1024).unwrap().bytes));
    draft.stop();
    assert_eq!(video_snapshot(&session), before);
    assert!(audible(&session.mix(0, 1024).unwrap()));
    session.apply(solo(track, true), revision).unwrap();
    assert_eq!(video_snapshot(&session)["sequence"]["audio"][1]["solo"], true);
    assert!(!audible(&session.mix(0, 1024).unwrap()));
    session.execute("edit.undo".into(), "{}".into()).unwrap();
    assert!(audible(&session.mix(0, 1024).unwrap()));
}

#[test]
fn failed_multi_import_leaves_document_and_history_unchanged() {
    let folder=TempDir::new().unwrap();let session=video(folder.path());
    let before=video_snapshot(&session);let saved=std::fs::read(folder.path().join("project.fcproj")).unwrap();
    let valid=fixture_png(folder.path(),"valid.png");let invalid=folder.path().join("bad.bin");std::fs::write(&invalid,b"not media").unwrap();
    assert!(session.add_media_many(vec![valid,invalid.to_string_lossy().into_owned()]).is_err());
    assert_eq!(video_snapshot(&session),before);assert_eq!(std::fs::read(folder.path().join("project.fcproj")).unwrap(),saved);
    assert!(session.add_media("../outside.wav".into()).is_err());
}
