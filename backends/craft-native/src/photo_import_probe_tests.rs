use super::*;
use tempfile::TempDir;

#[test]
fn warning_report_preserves_all_warnings_and_rejects_unbounded_reports() {
    let opened = json!({"width":2,"height":3,"layers":1,"warnings":["first", "second"]});
    let report = import_probe_report(&opened).unwrap();
    assert_eq!(report["warnings"], opened["warnings"]);
    assert_eq!(report["width"], 2);
    assert!(import_probe_report(&json!({"width":2,"height":3,"layers":1,"warnings":[null]})).is_err());
    assert!(import_probe_report(&json!({"width":2,"height":3,"layers":1,"warnings":["x".repeat(2049)]})).is_err());
    assert!(import_probe_report(&json!({"width":0,"height":3,"layers":1,"warnings":[]})).is_err());
    assert!(import_probe_report(&json!({"width":32768,"height":32768,"layers":1,"warnings":[]})).is_err());
}

#[test]
fn import_probe_does_not_save_or_modify_the_live_session() {
    let directory = TempDir::new().unwrap();
    let root = directory.path().canonicalize().unwrap();
    let source = root.join("source.png");
    let bytes = include_bytes!("../../../tests/fixtures/chart.png");
    std::fs::write(&source, bytes).unwrap();
    let session = PhotoSession::new(root.to_string_lossy().into_owned()).unwrap();
    assert!(session.inspect().is_err());
    let report = preflight_import_bytes(bytes).unwrap();
    assert_eq!(report["kind"], "codec_preflight");
    assert_eq!(report["completeImportReport"], false);
    assert!(report["width"].as_u64().unwrap() > 0);
    assert!(report["height"].as_u64().unwrap() > 0);
    assert!(report["codecWarnings"].is_array());
    let imported: Value = serde_json::from_str(&inspect_import_in_isolated_workspace(
        &root, &source.to_string_lossy()).unwrap()).unwrap();
    assert_eq!(imported["width"], report["width"]);
    assert_eq!(imported["height"], report["height"]);
    assert!(imported["warnings"].is_array());
    assert!(!directory.path().join("document.pcraft").exists());
    assert!(session.inspect().is_err());
    assert_eq!(std::fs::read(source).unwrap().as_slice(), bytes.as_slice());
}

#[test]
fn bounded_probe_rejects_unsupported_oversized_and_damaged_bytes() {
    assert!(preflight_import_bytes(&[]).is_err());
    assert!(preflight_import_bytes(&vec![0; 16 * 1024 * 1024 + 1]).is_err());
    assert!(preflight_import_bytes(b"GIF89a\x01\x00\x01\x00").is_err());
    let bytes = include_bytes!("../../../tests/fixtures/chart.png");
    assert!(preflight_import_bytes(&bytes[..16]).is_err());
    let mut oversized_header = bytes.to_vec();
    // PNG IHDR dimensions are big endian; also invalidates CRC, which must fail closed.
    oversized_header[16..20].copy_from_slice(&u32::MAX.to_be_bytes());
    assert!(preflight_import_bytes(&oversized_header).is_err());
}
