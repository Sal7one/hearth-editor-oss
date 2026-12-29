//! Included under `photo.rs` after the `hearth.photo.intensity` draft branch is wired.
use super::*;
use tempfile::TempDir;

fn setup(smart: bool) -> (TempDir, Arc<PhotoSession>) {
    let root = TempDir::new().unwrap();
    let source = root.path().join("source.png");
    std::fs::write(&source, include_bytes!("../../../tests/fixtures/chart.png")).unwrap();
    let session = PhotoSession::new(root.path().to_string_lossy().into_owned()).unwrap();
    session.open(source.to_string_lossy().into_owned()).unwrap();
    if smart { session.place_media(source.to_string_lossy().into_owned(), "{}".into()).unwrap(); }
    (root, session)
}

fn revision(session: &PhotoSession) -> u64 {
    serde_json::from_str::<Value>(&session.inspect().unwrap()).unwrap()["revision"].as_u64().unwrap()
}

fn intensity(id: &str, opacity: u64) -> Value {
    json!({"id":"hearth.photo.intensity","params":{"id":id,"params":{},"opacity":opacity}})
}

fn lookup(lut: &str, opacity: u64) -> Value {
    json!({"id":"hearth.photo.intensity","params":{
        "id":"image.adjustments.colorLookup",
        "params":{"lut":lut,"interpolation":"trilinear","dither":false},
        "opacity":opacity
    }})
}

fn assert_different_pixels(a: &[u8], b: &[u8]) {
    let a = photocraft_codecs::decode(a).unwrap();
    let b = photocraft_codecs::decode(b).unwrap();
    assert_eq!((a.width(), a.height()), (b.width(), b.height()));
    let (ac, bc) = (a.layout().channels(), b.layout().channels());
    assert!(ac >= 3 && bc >= 3);
    assert!((0..(a.width() * a.height()) as usize).any(|p| {
        (0..3).any(|c| a.sample_normalized(p * ac + c) != b.sample_normalized(p * bc + c))
    }), "the lookup should change at least one rendered color channel");
}

fn assert_same_pixels(a: &[u8], b: &[u8]) {
    let a = photocraft_codecs::decode(a).unwrap();
    let b = photocraft_codecs::decode(b).unwrap();
    assert_eq!((a.width(), a.height()), (b.width(), b.height()));
    let (ac, bc) = (a.layout().channels(), b.layout().channels());
    assert!(ac >= 3 && bc >= 3);
    for p in 0..(a.width() * a.height()) as usize {
        for c in 0..3 { assert_eq!(a.sample_normalized(p * ac + c), b.sample_normalized(p * bc + c)); }
    }
}

#[test]
fn gradient_map_intensity_previews_and_applies_on_raster_and_smart_layers() {
    for smart in [false, true] {
        let (_root, session) = setup(smart);
        let base = revision(&session);
        let before = session.frame(64).unwrap().bytes;
        let edit = |opacity| json!({"id":"hearth.photo.intensity","params":{
            "id":"image.adjustments.gradientMap","opacity":opacity,
            "params":{"stops":[[0,"#281040"],[1,"#ffbb66"]]}
        }});
        assert_eq!(session.preview(json!([edit(0)]).to_string(), base, 64).unwrap().bytes, before);
        let half = json!([edit(50)]).to_string();
        let full = json!([edit(100)]).to_string();
        let half_pixels = session.preview(half.clone(), base, 64).unwrap().bytes;
        let full_pixels = session.preview(full, base, 64).unwrap().bytes;
        assert_different_pixels(&half_pixels, &before);
        assert_different_pixels(&half_pixels, &full_pixels);
        assert_eq!(session.frame(64).unwrap().bytes, before);
        session.apply(half, base).unwrap();
        assert_same_pixels(&session.frame(64).unwrap().bytes, &half_pixels);
        session.execute("edit.undo".into(), "{}".into()).unwrap();
        assert_same_pixels(&session.frame(64).unwrap().bytes, &before);
    }
}

#[test]
fn camera_raw_preview_apply_and_undo_preserve_other_drafts() {
    let (_root, session) = setup(false);
    let base = revision(&session);
    let before = session.frame(64).unwrap().bytes;
    let edits = json!([
        {"id":"hearth.photo.intensity","params":{"id":"filter.cameraRaw","opacity":100,"params":{"temperature":20,"exposure":0.5}}},
        {"id":"hearth.photo.intensity","params":{"id":"filter.noise.addNoise","opacity":25,"params":{"amount":10,"seed":2}}}
    ]).to_string();
    let preview = session.preview(edits.clone(), base, 64).unwrap().bytes;
    assert_different_pixels(&preview, &before);
    assert_eq!(session.frame(64).unwrap().bytes, before);
    session.apply(edits, base).unwrap();
    assert_same_pixels(&session.frame(64).unwrap().bytes, &preview);
    session.execute("edit.undo".into(), "{}".into()).unwrap();
    assert_same_pixels(&session.frame(64).unwrap().bytes, &before);
}

#[test]
fn raster_and_smart_intensity_preview_apply_undo_reopen_and_export() {
    for smart in [false, true] {
        let (root, session) = setup(smart);
        let base = revision(&session);
        let original = session.frame(64).unwrap().bytes;
        let zero = json!([intensity("image.adjustments.invert", 0)]).to_string();
        assert_eq!(session.preview(zero, base, 64).unwrap().bytes, original);
        let half = json!([intensity("image.adjustments.invert", 50)]).to_string();
        let full = json!([intensity("image.adjustments.invert", 100)]).to_string();
        let half_preview = session.preview(half.clone(), base, 64).unwrap().bytes;
        let full_preview = session.preview(full, base, 64).unwrap().bytes;
        assert_ne!(half_preview, original, "half intensity should visibly change this fixture");
        assert_ne!(full_preview, half_preview, "full and half intensity should differ");
        assert_eq!(session.frame(64).unwrap().bytes, original, "previews must not commit");
        session.apply(half, base).unwrap();
        assert_eq!(session.frame(64).unwrap().bytes, half_preview);
        let reopened = PhotoSession::new(root.path().to_string_lossy().into_owned()).unwrap();
        assert_eq!(reopened.frame(64).unwrap().bytes, half_preview);
        let exports = root.path().join("exports"); std::fs::create_dir(&exports).unwrap();
        let output = exports.join("intensity.png");
        reopened.export(output.to_string_lossy().into_owned(), "png".into(), "{}".into()).unwrap();
        assert_same_pixels(&half_preview, &std::fs::read(output).unwrap());
        session.execute("edit.undo".into(), "{}".into()).unwrap();
        assert_eq!(session.frame(64).unwrap().bytes, original);
    }
}

#[test]
fn smart_effects_change_their_own_new_stack_entries() {
    let (_root, session) = setup(true);
    let base = revision(&session);
    let edits = json!([
        intensity("image.adjustments.invert", 50),
        intensity("image.adjustments.blackWhite", 25),
        intensity("filter.blur.gaussianBlur", 100),
    ]).to_string();
    let expected = session.preview(edits.clone(), base, 64).unwrap().bytes;
    session.apply(edits, base).unwrap();
    assert_eq!(session.frame(64).unwrap().bytes, expected);
    let snapshot: Value = serde_json::from_str(&session.inspect().unwrap()).unwrap();
    let active = snapshot["activeLayer"].as_u64().unwrap();
    let layer = snapshot["layers"].as_array().unwrap().iter().find(|v| v["id"].as_u64() == Some(active)).unwrap();
    let filters = layer["smartFilters"].as_array().unwrap();
    assert_eq!(filters.len(), 3);
    for (filter, expected) in filters.iter().zip([0.5, 0.25, 1.0]) {
        assert!((filter["opacity"].as_f64().unwrap() - expected).abs() < 1e-6);
    }
}

#[test]
fn smart_intensity_preserves_an_existing_filter_and_changes_only_the_new_one() {
    let (root, session) = setup(true);
    let first = json!([intensity("image.adjustments.invert", 70)]).to_string();
    session.apply(first, revision(&session)).unwrap();
    let before: Value = serde_json::from_str(&session.inspect().unwrap()).unwrap();
    let active = before["activeLayer"].as_u64().unwrap();
    let layer = before["layers"].as_array().unwrap().iter()
        .find(|v| v["id"].as_u64() == Some(active)).unwrap();
    let filters = layer["smartFilters"].as_array().unwrap();
    assert_eq!(filters.len(), 1);
    assert_eq!(filters[0]["command"], "image.adjustments.invert");
    assert!((filters[0]["opacity"].as_f64().unwrap() - 0.7).abs() < 1e-6);
    let existing = filters[0].clone();

    let base = revision(&session);
    let edits = json!([intensity("image.adjustments.blackWhite", 25)]).to_string();
    let expected = session.preview(edits.clone(), base, 64).unwrap().bytes;
    let after_preview: Value = serde_json::from_str(&session.inspect().unwrap()).unwrap();
    assert_eq!(after_preview, before, "preview must not change the existing stack");
    session.apply(edits, base).unwrap();
    assert_eq!(session.frame(64).unwrap().bytes, expected);

    // Compare the complete old entry, then identify and verify the new entry independently.
    for current in [session, PhotoSession::new(root.path().to_string_lossy().into_owned()).unwrap()] {
        let snapshot: Value = serde_json::from_str(&current.inspect().unwrap()).unwrap();
        let layer = snapshot["layers"].as_array().unwrap().iter()
            .find(|v| v["id"].as_u64() == Some(active)).unwrap();
        let filters = layer["smartFilters"].as_array().unwrap();
        assert_eq!(filters.len(), 2);
        assert_eq!(filters[0], existing, "the previously saved filter must stay unchanged");
        assert_eq!(filters[1]["command"], "image.adjustments.blackWhite");
        assert!((filters[1]["opacity"].as_f64().unwrap() - 0.25).abs() < 1e-6);
    }
}

#[test]
fn color_lookup_intensity_raster_and_smart_preview_apply_reopen_export_and_undo() {
    for smart in [false, true] {
        let (root, session) = setup(smart);
        let base = revision(&session);
        let before: Value = serde_json::from_str(&session.inspect().unwrap()).unwrap();
        let original = session.frame(64).unwrap().bytes;
        let zero = session.preview(json!([lookup("dayForNight", 0)]).to_string(), base, 64).unwrap().bytes;
        let half_edit = json!([lookup("dayForNight", 50)]).to_string();
        let half = session.preview(half_edit.clone(), base, 64).unwrap().bytes;
        let full = session.preview(json!([lookup("dayForNight", 100)]).to_string(), base, 64).unwrap().bytes;
        assert_same_pixels(&zero, &original);
        assert_different_pixels(&half, &original);
        assert_different_pixels(&full, &half);
        assert_eq!(serde_json::from_str::<Value>(&session.inspect().unwrap()).unwrap(), before);
        assert_same_pixels(&session.frame(64).unwrap().bytes, &original);

        session.apply(half_edit, base).unwrap();
        assert_same_pixels(&session.frame(64).unwrap().bytes, &half);
        let reopened = PhotoSession::new(root.path().to_string_lossy().into_owned()).unwrap();
        assert_same_pixels(&reopened.frame(64).unwrap().bytes, &half);
        let exports = root.path().join("exports");
        std::fs::create_dir(&exports).unwrap();
        let output = exports.join("lookup.png");
        reopened.export(output.to_string_lossy().into_owned(), "png".into(), "{}".into()).unwrap();
        assert_same_pixels(&half, &std::fs::read(output).unwrap());
        session.execute("edit.undo".into(), "{}".into()).unwrap();
        assert_same_pixels(&session.frame(64).unwrap().bytes, &original);
    }
}

#[test]
fn color_lookup_none_preview_and_new_smart_lookup_preserve_the_existing_stack() {
    let (root, session) = setup(true);
    session.apply(json!([intensity("image.adjustments.invert", 70)]).to_string(), revision(&session)).unwrap();
    let before: Value = serde_json::from_str(&session.inspect().unwrap()).unwrap();
    let active = before["activeLayer"].as_u64().unwrap();
    let layer = before["layers"].as_array().unwrap().iter()
        .find(|v| v["id"].as_u64() == Some(active)).unwrap();
    let filters = layer["smartFilters"].as_array().unwrap();
    assert_eq!(filters.len(), 1);
    let prior = filters[0].clone();
    assert_eq!(prior["command"], "image.adjustments.invert");
    let base = revision(&session);
    let committed = session.frame(64).unwrap().bytes;

    // The UI removes a None choice from the draft. Also test the native identity
    // lookup directly, without assuming it removes an already committed filter.
    let empty = session.preview("[]".into(), base, 64).unwrap().bytes;
    let none = session.preview(json!([lookup("none", 50)]).to_string(), base, 64).unwrap().bytes;
    assert_same_pixels(&empty, &committed);
    assert_same_pixels(&none, &committed);
    assert_eq!(serde_json::from_str::<Value>(&session.inspect().unwrap()).unwrap(), before);
    assert!(session.apply("[]".into(), base).is_err());

    let edit = json!([lookup("dayForNight", 25)]).to_string();
    let preview = session.preview(edit.clone(), base, 64).unwrap().bytes;
    assert_different_pixels(&preview, &committed);
    assert_eq!(serde_json::from_str::<Value>(&session.inspect().unwrap()).unwrap(), before);
    session.apply(edit, base).unwrap();
    assert_same_pixels(&session.frame(64).unwrap().bytes, &preview);
    for current in [session, PhotoSession::new(root.path().to_string_lossy().into_owned()).unwrap()] {
        let snapshot: Value = serde_json::from_str(&current.inspect().unwrap()).unwrap();
        let layer = snapshot["layers"].as_array().unwrap().iter()
            .find(|v| v["id"].as_u64() == Some(active)).unwrap();
        let filters = layer["smartFilters"].as_array().unwrap();
        assert_eq!(filters.len(), 2);
        assert_eq!(filters[0], prior);
        assert_eq!(filters[1]["command"], "image.adjustments.colorLookup");
        assert!((filters[1]["opacity"].as_f64().unwrap() - 0.25).abs() < 1e-6);
    }
}

#[test]
fn invalid_intensity_never_changes_the_committed_document() {
    let (_root, session) = setup(false);
    let base = revision(&session);
    let before = session.frame(64).unwrap().bytes;
    for body in [
        json!({"id":"image.adjustments.invert","params":{},"opacity":101}),
        json!({"id":"file.save","params":{},"opacity":50}),
        json!({"id":"image.adjustments.invert","params":[],"opacity":50}),
    ] {
        let edits = json!([{"id":"hearth.photo.intensity","params":body}]).to_string();
        assert!(session.apply(edits, base).is_err());
        assert_eq!(session.frame(64).unwrap().bytes, before);
    }
}
