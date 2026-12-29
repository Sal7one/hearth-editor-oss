//! Additional FilmCraft operations on a saved project snapshot. Keep these
//! independent of the UniFFI ABI in the packaged FilmCraft runtime.
use jni::JNIEnv;
use jni::objects::{JObject, JString};
use serde_json::Value;
use std::io::{BufWriter, Write};
use std::panic::{AssertUnwindSafe, catch_unwind};
use std::path::Path;
use tempfile::NamedTempFile;

mod curve;
mod relocate;
mod reorder;
mod retime;

pub(crate) fn sequence_mut<'p>(
    project: &'p mut Value,
    args: &Value,
) -> Result<&'p mut Value, String> {
    let sequence = args["sequence"].as_u64().ok_or("Missing sequence ID")?;
    if project["view"]["active_sequence"].as_u64() != Some(sequence) {
        return Err("Active sequence changed. Refresh the timeline and try again.".into());
    }
    project
        .pointer_mut(&format!("/project/items/{sequence}/kind/Sequence"))
        .filter(|v| v.is_object())
        .ok_or_else(|| "Active sequence is missing from the FilmCraft project".into())
}

fn transform(source: &Path, destination: &Path, operation: &str) -> Result<(), String> {
    let args: Value = serde_json::from_str(operation).map_err(|e| format!("Invalid edit: {e}"))?;
    let apply = match args["kind"].as_str() {
        Some("retime") => retime::apply,
        Some("relocate") => relocate::apply,
        Some("reorder") => reorder::apply,
        _ => return Err("Unsupported FilmCraft edit".into()),
    };
    let mut project: Value = serde_json::from_slice(
        &std::fs::read(source).map_err(|e| format!("Cannot read FilmCraft snapshot: {e}"))?,
    )
    .map_err(|e| format!("Invalid FilmCraft snapshot: {e}"))?;
    if project["format"] != "filmcraft.project" {
        return Err("Expected a FilmCraft project snapshot".into());
    }
    apply(&mut project, &args)?;
    save_snapshot(&project, destination).map_err(|e| format!("Cannot save FilmCraft snapshot: {e}"))
}

fn save_snapshot(project: &Value, destination: &Path) -> std::io::Result<()> {
    // Publish only a complete file in the same directory. persist_noclobber
    // also prevents overwriting the original if the caller reuses its path.
    let parent = destination.parent().unwrap_or(Path::new("."));
    let mut temp = NamedTempFile::new_in(parent)?;
    {
        let mut writer = BufWriter::new(temp.as_file_mut());
        serde_json::to_writer(&mut writer, project)?;
        writer.flush()?;
    }
    temp.as_file().sync_all()?;
    temp.persist_noclobber(destination)?;
    Ok(())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_hearth_craft_CraftExtras_transform(
    mut env: JNIEnv,
    _receiver: JObject,
    source: JString,
    destination: JString,
    operation: JString,
) {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let mut read = |s: &JString| -> Result<String, String> {
            env.get_string(s)
                .map(Into::into)
                .map_err(|e| format!("Invalid FilmCraft argument: {e}"))
        };
        transform(
            Path::new(&read(&source)?),
            Path::new(&read(&destination)?),
            &read(&operation)?,
        )
    }));
    if let Err(error) = result.unwrap_or_else(|_| Err("FilmCraft edit failed".into())) {
        let _ = env.throw_new("java/lang/IllegalStateException", error);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;
    use std::fs;

    #[test]
    fn requires_the_current_sequence() {
        let mut envelope = json!({
            "view": {"active_sequence": 42},
            "project": {"items": {"42": {"kind": {"Sequence": {"name": "Main"}}}}}
        });
        assert!(sequence_mut(&mut envelope, &json!({})).is_err());
        assert!(sequence_mut(&mut envelope, &json!({"sequence": 43})).is_err());
        assert_eq!(
            sequence_mut(&mut envelope, &json!({"sequence": 42})).unwrap()["name"],
            "Main"
        );
    }

    #[test]
    fn preserves_order_and_precision_and_never_replaces_a_snapshot() {
        let dir = tempfile::tempdir().unwrap();
        let destination = dir.path().join("edited.fcraft");
        let raw = r#"{"view":"🎬","n":0.12345678901234567890123,"future":18446744073709551616}"#;
        save_snapshot(&serde_json::from_str(raw).unwrap(), &destination).unwrap();
        let error = save_snapshot(&Value::Null, &destination).unwrap_err();
        assert_eq!(error.kind(), std::io::ErrorKind::AlreadyExists);
        assert_eq!(fs::read_to_string(&destination).unwrap(), raw);
        assert_eq!(fs::read_dir(dir.path()).unwrap().count(), 1);
    }

    #[test]
    fn writes_only_the_requested_edit_and_preserves_the_original() {
        let dir = tempfile::tempdir().unwrap();
        let source = dir.path().join("original.fcproj");
        let destination = dir.path().join("edited.fcproj");
        let input = json!({
            "format": "filmcraft.project", "schema_version": 18,
            "project": {"items": {"1": {"kind": {"Media": {
                "media": {"File": {"path": "/old/assets/clip.mp4"}}
            }}}}},
            "future": {"name": "/old/assets/clip.mp4"}
        });
        fs::write(&source, input.to_string()).unwrap();
        let operation = r#"{"kind":"relocate","sourceRoot":"/old","destinationRoot":"/new"}"#;
        transform(&source, &destination, operation).unwrap();
        assert!(transform(&source, &source, operation).is_err());
        assert_eq!(fs::read_to_string(&source).unwrap(), input.to_string());
        let mut expected = input;
        expected["project"]["items"]["1"]["kind"]["Media"]["media"]["File"]["path"] =
            json!("/new/assets/clip.mp4");
        assert_eq!(
            fs::read_to_string(destination).unwrap(),
            expected.to_string()
        );
    }

    #[test]
    fn failed_operations_never_publish() {
        let dir = tempfile::tempdir().unwrap();
        let source = dir.path().join("input.fcraft");
        let destination = dir.path().join("edited.fcraft");
        let input = r#"{"format":"filmcraft.project"}"#;
        fs::write(&source, input).unwrap();
        for operation in ["{", "{}", r#"{"kind":"reorder"}"#, r#"{"kind":"retime"}"#] {
            assert!(transform(&source, &destination, operation).is_err());
            assert!(!destination.exists());
        }
        assert_eq!(fs::read_to_string(&source).unwrap(), input);
    }
}
