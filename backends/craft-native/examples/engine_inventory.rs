//! Compare the native registries with Hearth's session APIs and read FilmCraft’s effect catalog.
//! Run scripts/craft-backends.py verify before capturing this host inventory.
use hearth_craft::{PhotoSession, VideoSession};
use serde_json::{Value, json};
use std::collections::BTreeMap;

fn catalog(
    engine: &str,
    registry: impl Iterator<Item = (&'static str, bool, &'static str)>,
    raw: String,
) -> Vec<Value> {
    let mut expected = BTreeMap::new();
    for (id, journal, params) in registry {
        assert!(
            expected.insert(id, (journal, params)).is_none(),
            "{engine}: duplicate native ID {id}"
        );
    }
    let mut commands: Vec<Value> = serde_json::from_str(&raw).expect("bridge command list");
    commands.sort_by(|a, b| a["id"].as_str().cmp(&b["id"].as_str()));
    for command in &commands {
        let id = command["id"].as_str().expect("bridge ID");
        let (journal, params) = expected
            .remove(id)
            .unwrap_or_else(|| panic!("{engine}: unexpected or duplicate bridge ID {id}"));
        assert_eq!(
            command["journal"], journal,
            "{engine}: journal mismatch for {id}"
        );
        assert_eq!(
            command["params"], params,
            "{engine}: parameter help mismatch for {id}"
        );
        let previewable = command["previewable"]
            .as_bool()
            .expect("bridge preview flag");
        assert!(
            !previewable || journal,
            "{engine}: non-journal command {id} admitted for preview"
        );
    }
    assert!(
        expected.is_empty(),
        "{engine}: missing bridge entries {expected:?}"
    );
    commands
}

fn main() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let path = |name: &str| dir.path().join(name).to_string_lossy().into_owned();
    let photo = PhotoSession::new(path("photo")).expect("empty photo session");
    let video = VideoSession::new(path("video")).expect("empty video session");
    // The same read-only query CraftViewModel uses for Workshop. No edits or exports.
    let raw = video
        .execute("effects.list".into(), json!({"detail": true}).to_string())
        .expect("list FilmCraft effects");
    let effects: Vec<Value> = serde_json::from_str(&raw).expect("effect definitions");
    assert!(!effects.is_empty(), "missing FilmCraft effects");
    let report = json!({
        "source": "hearth-host-empty-session-v1",
        "photo": {"commands": catalog("photo", photocraft_engine::command_specs().iter().map(|s| (s.id, s.journal, s.params)), photo.commands())},
        "video": {"effects": effects, "commands": catalog("video", filmcraft_engine::command_specs().iter().map(|s| (s.id, s.journal, s.params)), video.commands())},
    });
    println!("{report}");
}
