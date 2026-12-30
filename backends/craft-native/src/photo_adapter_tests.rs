use super::*;
use tempfile::TempDir;

#[test]
fn cancelled_photo_preview_leaves_project_and_pixels_unchanged() {
    let root=TempDir::new().unwrap();
    let session=PhotoSession::new(root.path().to_string_lossy().into_owned()).unwrap();
    session.create(json!({"width":32,"height":24,"background":"white"}).to_string()).unwrap();
    let before=std::fs::read(root.path().join("document.pcraft")).unwrap();
    let frame=session.frame(64).unwrap().bytes;
    let revision=serde_json::from_str::<Value>(&session.inspect().unwrap()).unwrap()["revision"].as_u64().unwrap();
    let token=PreviewCancel::new();token.cancel();assert!(token.is_cancelled());
    let result=session.preview_cancellable(json!([{"id":"image.adjustments.invert","params":{}}]).to_string(),revision,64,token);
    assert!(result.is_err());
    assert_eq!(session.frame(64).unwrap().bytes,frame);
    assert_eq!(std::fs::read(root.path().join("document.pcraft")).unwrap(),before);
}

fn photo_fixture(root:&Path)->Arc<PhotoSession> {
    let session=PhotoSession::new(root.to_string_lossy().into_owned()).unwrap();
    session.create(json!({"width":32,"height":24,"background":"white"}).to_string()).unwrap();
    std::fs::create_dir(root.join("exports")).unwrap();session
}

#[test]
fn position_lock_projection_is_read_only_and_tracks_the_active_layer() {
    fn active_lock(session: &PhotoSession) -> bool {
        let view: Value = serde_json::from_str(&session.inspect().unwrap()).unwrap();
        fn find(layers: &[Value], id: u64) -> Option<bool> {
            for layer in layers {
                if layer["id"].as_u64() == Some(id) {
                    return layer["hearthPositionLocked"].as_bool();
                }
                if let Some(found) = layer["children"].as_array().and_then(|children| find(children, id)) {
                    return Some(found);
                }
            }
            None
        }
        find(view["layers"].as_array().unwrap(), view["activeLayer"].as_u64().unwrap()).unwrap()
    }

    let root = TempDir::new().unwrap();
    let session = photo_fixture(root.path());
    session.execute("layer.new.layer".into(), "{}".into()).unwrap();
    assert!(!active_lock(&session));
    session.execute("layer.setProps".into(), json!({"locks":{"position":true}}).to_string()).unwrap();
    let bytes = std::fs::read(root.path().join("document.pcraft")).unwrap();
    let before = session.inspect().unwrap();
    assert!(active_lock(&session));
    assert_eq!(session.inspect().unwrap(), before);
    assert_eq!(std::fs::read(root.path().join("document.pcraft")).unwrap(), bytes);
    session.execute("layer.setProps".into(), json!({"locks":{"position":false}}).to_string()).unwrap();
    assert!(!active_lock(&session));
}

#[test]
fn hiding_one_layer_with_a_new_mask_is_previewed_without_changing_the_document() {
    let root = TempDir::new().unwrap();
    let session = photo_fixture(root.path());
    session.execute("layer.new.layer".into(), "{}".into()).unwrap();
    session.execute("edit.fill".into(), json!({"color":"#ff0000"}).to_string()).unwrap();
    let view: Value = serde_json::from_str(&session.inspect().unwrap()).unwrap();
    let revision = view["revision"].as_u64().unwrap();
    let layer = view["activeLayer"].as_u64().unwrap();
    let document = std::fs::read(root.path().join("document.pcraft")).unwrap();
    let before = session.frame(64).unwrap().bytes;
    let commands = json!([{"id":"layer.layerMask.hideAll","params":{"layer":layer}}]).to_string();
    let preview = session.preview(commands.clone(), revision, 64).unwrap().bytes;
    assert_ne!(preview, before);
    assert_eq!(session.frame(64).unwrap().bytes, before);
    assert_eq!(std::fs::read(root.path().join("document.pcraft")).unwrap(), document);
    session.apply(commands, revision).unwrap();
    assert_eq!(session.frame(64).unwrap().bytes, preview);
    let mask_view: Value = serde_json::from_str(&session.inspect().unwrap()).unwrap();
    let next_revision = mask_view["revision"].as_u64().unwrap();
    let adjust = json!([{"id":"layer.layerMask.edit","params":{"layer":layer,"density":0}}]).to_string();
    let adjusted = session.preview(adjust.clone(), next_revision, 64).unwrap().bytes;
    assert_eq!(adjusted, before);
    assert_eq!(session.frame(64).unwrap().bytes, preview);
    session.apply(adjust, next_revision).unwrap();
    assert_eq!(session.frame(64).unwrap().bytes, adjusted);
    session.execute("edit.undo".into(), "{}".into()).unwrap();
    assert_eq!(session.frame(64).unwrap().bytes, preview);
    session.execute("edit.undo".into(), "{}".into()).unwrap();
    assert_eq!(session.frame(64).unwrap().bytes, before);
}

#[test]
fn webp_quality_controls_lossy_output_and_export_does_not_retarget_document() {
    let root=TempDir::new().unwrap();let session=photo_fixture(root.path());
    let before=session.inspect().unwrap();let original=std::fs::read(root.path().join("document.pcraft")).unwrap();
    let lossy=root.path().join("exports/lossy.webp");
    session.export(lossy.to_string_lossy().into_owned(),"webp".into(),json!({"quality":65}).to_string()).unwrap();
    assert!(matches!(photocraft_codecs::webp_encoding(&std::fs::read(&lossy).unwrap()),Some(photocraft_codecs::WebpEncoding::Lossy{..})));
    let lossless=root.path().join("exports/lossless.webp");
    session.export(lossless.to_string_lossy().into_owned(),"webp".into(),json!({"webpLossless":true}).to_string()).unwrap();
    assert_eq!(photocraft_codecs::webp_encoding(&std::fs::read(&lossless).unwrap()),Some(photocraft_codecs::WebpEncoding::Lossless));
    let layered=root.path().join("exports/copy.pcraft");
    session.export(layered.to_string_lossy().into_owned(),"pcraft".into(),"{}".into()).unwrap();
    assert_eq!(session.inspect().unwrap(),before);
    assert_eq!(std::fs::read(root.path().join("document.pcraft")).unwrap(),original);
}

#[test]
fn invalid_export_options_and_outside_staging_fail_without_writing() {
    let root=TempDir::new().unwrap();let session=photo_fixture(root.path());
    for (format,options) in [("png",json!({"quality":50})),("png",json!({"unknown":true})),
        ("png",json!({"pngCompression":"wrong"})),("jpg",json!({"quality":101})),
        ("webp",json!({"webpLossless":true,"quality":50}))] {
        let dest=root.path().join(format!("exports/out.{format}"));
        assert!(session.export(dest.to_string_lossy().into_owned(),format.into(),options.to_string()).is_err());
        assert!(!dest.exists());
    }
    let document=root.path().join("document.pcraft");let before=std::fs::read(&document).unwrap();
    assert!(session.export(document.to_string_lossy().into_owned(),"png".into(),"{}".into()).is_err());
    assert_eq!(std::fs::read(&document).unwrap(),before);
}

#[test]
fn batch_resize_and_private_exports_reopen_at_requested_size() {
    let root = TempDir::new().unwrap();
    let source = include_bytes!("../../../tests/fixtures/chart.png");
    std::fs::write(root.path().join("input.png"), source).unwrap();
    let session = photo_fixture(root.path());
    let opened: Value = serde_json::from_str(&session.open("input.png".into()).unwrap()).unwrap();
    let resize = json!([{"id":"image.imageSize","params":{"width":32,"height":24,"resample":"automatic"}}]);
    session.apply(resize.to_string(), opened["revision"].as_u64().unwrap()).unwrap();
    for (format, mut options) in [
        ("png", json!({"pngCompression":"default"})),
        ("jpg", json!({"jpegQuality":90,"jpegFormat":"baseline"})),
        ("webp", json!({"webpLossless":false,"webpQuality":90})),
    ] {
        options["embedMetadata"] = json!(false);
        options["embedIcc"] = json!(true);
        options["xmp"] = json!("none");
        let output = format!("exports/out.{format}");
        session.export(output.clone(), format.into(), options.to_string()).unwrap();
        let check = TempDir::new().unwrap();
        let reader = photo_fixture(check.path());
        let input = format!("input.{format}");
        std::fs::copy(root.path().join(&output), check.path().join(&input)).unwrap();
        let info: Value = serde_json::from_str(&reader.open(input).unwrap()).unwrap();
        assert_eq!(info["width"], 32);
        assert_eq!(info["height"], 24);
    }
    assert_eq!(std::fs::read(root.path().join("input.png")).unwrap(), source);
}

#[test]
fn isolated_photo_exports_preserve_document_history_and_reject_stale_requests() {
    let root = TempDir::new().unwrap();
    let session = photo_fixture(root.path());
    session.execute("layer.new.layer".into(), "{}".into()).unwrap();
    session.execute("layer.new.layer".into(), "{}".into()).unwrap();
    session.execute("edit.undo".into(), "{}".into()).unwrap();
    let before = session.inspect().unwrap();
    let view: Value = serde_json::from_str(&before).unwrap();
    let rev = view["revision"].as_u64().unwrap();
    let id = view["activeLayer"].as_u64().unwrap();
    let saved = std::fs::read(root.path().join("document.pcraft")).unwrap();
    let export = |name: &str, revision, layer, trim| {
        session.export_snapshot(format!("exports/{name}.png"), "png".into(), "{}".into(), revision, layer, trim)
    };
    export("isolated", rev, Some(id), false).unwrap();
    export("fitted", rev, None, true).unwrap();
    let bytes = |name: &str| std::fs::read(root.path().join(format!("exports/{name}.png"))).unwrap();
    assert_ne!(bytes("isolated"), bytes("fitted"));
    assert!(export("empty", rev, Some(id), true).is_err());
    assert!(export("stale", rev + 1, None, true).is_err());
    assert!(export("absent", rev, Some(u64::MAX), false).is_err());
    assert_eq!(std::fs::read_dir(root.path().join("exports")).unwrap().count(), 2);
    assert_eq!(session.inspect().unwrap(), before);
    assert_eq!(std::fs::read(root.path().join("document.pcraft")).unwrap(), saved);
    session.execute("edit.redo".into(), "{}".into()).unwrap();
    let after: Value = serde_json::from_str(&session.inspect().unwrap()).unwrap();
    assert_eq!(after["layers"].as_array().unwrap().len(), 3);
}

#[test]
fn capabilities_report_actual_codecs_and_batch_export_is_scoped() {
    let root=TempDir::new().unwrap();let session=photo_fixture(root.path());
    let caps:Value=serde_json::from_str(&session.export_capabilities()).unwrap();
    let codecs=caps["codecs"].as_array().unwrap();
    let find=|extension:&str|codecs.iter().find(|entry|entry["extensions"].as_array().unwrap().iter().any(|e|e.as_str()==Some(extension))).unwrap();
    assert_eq!(find("png")["write"],true);assert_eq!(find("webp")["write"],true);assert_eq!(find("heif")["write"],false);
    let dir=root.path().join("exports/layers");
    assert!(session.export_layers(dir.to_string_lossy().into_owned(),"{}".into()).is_err());
    session.execute("layer.new.layer".into(), "{}".into()).unwrap();
    assert!(session.export_layers(root.path().join("batch").to_string_lossy().into_owned(),"{}".into()).is_err());
    let result:Value=serde_json::from_str(&session.export_layers(dir.to_string_lossy().into_owned(),json!({"format":"png"}).to_string()).unwrap()).unwrap();
    let files=result["files"].as_array().unwrap();assert_eq!(files.len(), 2);
    // PhotoCraft appends "/name" to the canonical directory in its JSON report.
    // Windows verbatim paths require native separators for filesystem calls.
    let canonical_dir=dir.canonicalize().unwrap();
    for file in files {
        let path=std::path::PathBuf::from(file.as_str().unwrap().replace('/', std::path::MAIN_SEPARATOR_STR));
        assert_eq!(path.parent(), Some(canonical_dir.as_path()));
        assert!(path.is_file());
    }
}

#[test]
fn placed_media_is_native_undoable_and_refuses_external_paths() {
    let root=TempDir::new().unwrap();let session=photo_fixture(root.path());
    let fixture=root.path().join("fixture.png");
    std::fs::write(&fixture,include_bytes!("../../../tests/fixtures/chart.png")).unwrap();
    let before:Value=serde_json::from_str(&session.inspect().unwrap()).unwrap();
    assert!(session.place_media("../outside.png".into(),"{}".into()).is_err());
    let after:Value=serde_json::from_str(&session.place_media(fixture.to_string_lossy().into_owned(),"{}".into()).unwrap()).unwrap();
    assert!(after["document"]["layers"].as_array().unwrap().len()>before["layers"].as_array().unwrap().len());
    session.execute("edit.undo".into(),"{}".into()).unwrap();
    let undone:Value=serde_json::from_str(&session.inspect().unwrap()).unwrap();
    assert_eq!(undone["layers"].as_array().unwrap().len(),before["layers"].as_array().unwrap().len());
}

#[test]
fn live_filter_and_adjustment_preview_apply_inspect_and_reopen() {
    let root = TempDir::new().unwrap();
    let session = photo_fixture(root.path());
    let snapshot = |s: &PhotoSession| serde_json::from_str::<Value>(&s.inspect().unwrap()).unwrap();
    let before = snapshot(&session);
    let rev = before["revision"].as_u64().unwrap();
    let changes = json!([
        {"id":"layer.newAdjustmentLayer.brightnessContrast","params":{"brightness":-30,"contrast":0}},
        {"id":"layer.newFilterLayer.blur.gaussianBlur","params":{"radius":2.0}},
    ]).to_string();
    let preview = session.preview(changes.clone(), rev, 64).unwrap();
    assert_eq!(snapshot(&session), before);
    session.apply(changes, rev).unwrap();
    let reopened = PhotoSession::new(root.path().to_string_lossy().into_owned()).unwrap();
    let restored = snapshot(&reopened);
    let layers = restored["layers"].as_array().unwrap();
    assert!(layers.iter().any(|l| l["filterLayer"]["command"] == "filter.blur.gaussianBlur"));
    assert!(layers.iter().any(|l| l["adjustment"]["kind"] == "brightnessContrast"));
    assert_eq!(reopened.frame(64).unwrap().bytes, preview.bytes);
    session.execute("edit.undo".into(), "{}".into()).unwrap();
    assert_eq!(snapshot(&session)["layers"], before["layers"]);
}
