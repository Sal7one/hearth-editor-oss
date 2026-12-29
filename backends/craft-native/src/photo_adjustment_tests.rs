//! Host integration checks for the native commands used by the typed photo inspectors.
//! Include under photo.rs with `#[cfg(test)] #[path = "photo_adjustment_tests.rs"] mod photo_adjustment_tests;`.
use super::*;
use tempfile::TempDir;

fn fixture() -> (TempDir, Arc<PhotoSession>) {
    let directory = TempDir::new().unwrap();
    let source = directory.path().join("source.png");
    std::fs::write(
        &source,
        include_bytes!("../../../tests/fixtures/chart.png"),
    )
    .unwrap();
    let session = PhotoSession::new(directory.path().to_string_lossy().into_owned()).unwrap();
    session.open(source.to_string_lossy().into_owned()).unwrap();
    (directory, session)
}

fn revision(session: &PhotoSession) -> u64 {
    serde_json::from_str::<Value>(&session.inspect().unwrap()).unwrap()["revision"]
        .as_u64()
        .unwrap()
}

/// Decode both PNGs independently; encoded PNG bytes alone do not establish pixel parity.
fn pixels(png: &[u8]) -> (u32, u32, Vec<f32>) {
    let image = photocraft_codecs::decode(png).unwrap();
    let channels = image.layout().channels();
    assert!(channels >= 3);
    let mut rgb = Vec::with_capacity((image.width() * image.height() * 3) as usize);
    for index in 0..(image.width() * image.height()) as usize {
        for channel in 0..3 {
            rgb.push(image.sample_normalized(index * channels + channel));
        }
    }
    (image.width(), image.height(), rgb)
}

#[test]
fn typed_photo_adjustments_preview_without_commit_then_apply_reopen_and_export() {
    let (directory, session) = fixture();
    let base_revision = revision(&session);
    let saved_path = directory.path().join("document.pcraft");
    let original_document = std::fs::read(&saved_path).unwrap();
    let original = session.frame(64).unwrap().bytes;
    let original_pixels = pixels(&original);
    let operations = [
        json!({"id":"image.adjustments.brightnessContrast", "params":{
            "brightness":18, "contrast":-12, "legacy":false
        }}),
        json!({"id":"image.adjustments.exposure", "params":{
            "exposure":0.8, "offset":0.04, "gamma":1.1
        }}),
        json!({"id":"image.adjustments.vibrance", "params":{
            "vibrance":35, "saturation":-15
        }}),
    ];

    for operation in &operations {
        let preview = session
            .preview(json!([operation]).to_string(), base_revision, 64)
            .unwrap();
        assert_ne!(pixels(&preview.bytes), original_pixels, "{operation} should affect this fixture");
        assert_eq!(pixels(&session.frame(64).unwrap().bytes), original_pixels);
        assert_eq!(revision(&session), base_revision);
        assert_eq!(std::fs::read(&saved_path).unwrap(), original_document);
    }

    let edits = json!(operations).to_string();
    let preview = session.preview(edits.clone(), base_revision, 64).unwrap().bytes;
    let preview_pixels = pixels(&preview);
    assert_ne!(preview_pixels, original_pixels);
    assert_eq!(std::fs::read(&saved_path).unwrap(), original_document);
    session.apply(edits, base_revision).unwrap();
    assert_eq!(revision(&session), base_revision + 1, "combined edits commit as one group");
    assert_eq!(pixels(&session.frame(64).unwrap().bytes), preview_pixels);

    session.execute("edit.undo".into(), "{}".into()).unwrap();
    assert_eq!(pixels(&session.frame(64).unwrap().bytes), original_pixels);
    session.execute("edit.redo".into(), "{}".into()).unwrap();
    assert_eq!(pixels(&session.frame(64).unwrap().bytes), preview_pixels);

    let reopened = PhotoSession::new(directory.path().to_string_lossy().into_owned()).unwrap();
    assert_eq!(pixels(&reopened.frame(64).unwrap().bytes), preview_pixels);
    let exports = directory.path().join("exports");
    std::fs::create_dir(&exports).unwrap();
    let output = exports.join("adjusted.png");
    reopened
        .export(output.to_string_lossy().into_owned(), "png".into(), "{}".into())
        .unwrap();
    assert_eq!(pixels(&std::fs::read(output).unwrap()), preview_pixels);
}
