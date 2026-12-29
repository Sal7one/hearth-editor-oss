use super::*;
use tempfile::TempDir;

fn snapshot(session:&PhotoSession)->Value {serde_json::from_str(&session.inspect().unwrap()).unwrap()}
fn project(root:&Path)->Arc<PhotoSession> {
    let session=PhotoSession::new(root.to_string_lossy().into_owned()).unwrap();
    session.create(json!({"width":64,"height":48,"background":"white"}).to_string()).unwrap();
    session
}

#[test]
fn placement_is_a_preview_until_one_grouped_apply_and_undo() {
    let folder=TempDir::new().unwrap();let session=project(folder.path());
    let asset=folder.path().join("placed.png");
    std::fs::write(&asset,include_bytes!("../../../tests/fixtures/chart.png")).unwrap();
    let before=snapshot(&session);let revision=before["revision"].as_u64().unwrap();
    let saved=std::fs::read(folder.path().join("document.pcraft")).unwrap();
    let frame=session.frame(64).unwrap().bytes;
    let changes=json!([
        {"id":"hearth.place","params":{"path":asset.to_string_lossy()}},
        {"id":"image.adjustments.invert","params":{}}
    ]).to_string();
    let preview=session.preview(changes.clone(),revision,64).unwrap().bytes;
    assert_ne!(preview,frame);
    assert_eq!(session.frame(64).unwrap().bytes,frame);
    assert_eq!(snapshot(&session),before);
    assert_eq!(std::fs::read(folder.path().join("document.pcraft")).unwrap(),saved);
    session.apply(changes.clone(),revision).unwrap();
    assert_eq!(session.frame(64).unwrap().bytes,preview);
    assert!(snapshot(&session)["layers"].as_array().unwrap().len()>before["layers"].as_array().unwrap().len());
    assert!(session.apply(changes,revision).is_err());
    session.execute("edit.undo".into(),"{}".into()).unwrap();
    assert_eq!(session.frame(64).unwrap().bytes,frame);
    assert_eq!(snapshot(&session)["layers"].as_array().unwrap().len(),before["layers"].as_array().unwrap().len());
    session.execute("edit.redo".into(),"{}".into()).unwrap();
    assert_eq!(session.frame(64).unwrap().bytes,preview);
    let reopened=PhotoSession::new(folder.path().to_string_lossy().into_owned()).unwrap();
    assert_eq!(reopened.frame(64).unwrap().bytes,preview);
}

#[test]
fn placement_refuses_missing_and_external_assets_without_writes() {
    let folder=TempDir::new().unwrap();let other=TempDir::new().unwrap();let session=project(folder.path());
    let external=other.path().join("outside.png");
    std::fs::write(&external,include_bytes!("../../../tests/fixtures/chart.png")).unwrap();
    let before=snapshot(&session);let revision=before["revision"].as_u64().unwrap();
    let saved=std::fs::read(folder.path().join("document.pcraft")).unwrap();
    for path in [external,folder.path().join("missing.png")] {
        let change=json!([{"id":"hearth.place","params":{"path":path.to_string_lossy()}}]).to_string();
        assert!(session.preview(change.clone(),revision,64).is_err());
        assert!(session.apply(change,revision).is_err());
    }
    assert_eq!(snapshot(&session),before);
    assert_eq!(std::fs::read(folder.path().join("document.pcraft")).unwrap(),saved);
}

#[test]
fn native_clipboard_is_available_to_preview_and_grouped_apply() {
    let folder=TempDir::new().unwrap();let session=project(folder.path());
    session.execute("select.all".into(),"{}".into()).unwrap();
    session.execute("edit.copy".into(),"{}".into()).unwrap();
    let before=snapshot(&session);let revision=before["revision"].as_u64().unwrap();
    let command=json!([{"id":"edit.paste","params":{}}]).to_string();
    let preview=session.preview(command.clone(),revision,64).unwrap().bytes;
    assert_eq!(snapshot(&session),before);
    session.apply(command,revision).unwrap();
    assert_eq!(session.frame(64).unwrap().bytes,preview);
    assert!(snapshot(&session)["layers"].as_array().unwrap().len()>before["layers"].as_array().unwrap().len());
    session.execute("edit.undo".into(),"{}".into()).unwrap();
    assert_eq!(snapshot(&session)["layers"].as_array().unwrap().len(),before["layers"].as_array().unwrap().len());
}
