//! Rebase only FilmCraft MediaRef::File values, never titles, marker text or item IDs.
use serde_json::Value;
use std::path::{Component, Path};

pub(crate) fn apply(project: &mut Value, args: &Value) -> Result<(), String> {
    let root = |key: &str| {
        args[key]
            .as_str()
            .map(Path::new)
            .filter(|p| p.is_absolute())
            .ok_or_else(|| "Missing project location".to_string())
    };
    let source = root("sourceRoot")?;
    let destination = root("destinationRoot")?;
    if source == destination {
        return Err("The edited copy needs its own folder".into());
    }
    let portable = project["schema_version"].as_u64().is_some_and(|v| v >= 19);
    let items = project
        .pointer_mut("/project/items")
        .and_then(Value::as_object_mut)
        .ok_or("Missing FilmCraft project items")?;
    for item in items.values_mut() {
        let Some(media) = item.pointer_mut("/kind/Media") else {
            continue;
        };
        for key in ["media", "proxy"] {
            let Some(file) = media.get_mut(key).and_then(|v| v.get_mut("File")) else {
                continue;
            };
            let path = Path::new(
                file["path"]
                    .as_str()
                    .ok_or("Invalid FilmCraft media path")?,
            );
            let relative = if path.is_absolute() {
                path.strip_prefix(source)
                    .map_err(|_| "Relink external media before making a copy")?
            } else {
                path
            };
            let mut parts = relative.components();
            if !(matches!(parts.next(), Some(Component::Normal(folder)) if folder == "assets" || folder == "overlays")
                && matches!(parts.next(), Some(Component::Normal(_)))
                && parts.next().is_none())
            {
                return Err("Relink the media in this project before making a copy".into());
            }
            let rebased = if portable { relative.to_owned() } else { destination.join(relative) };
            file["path"] = Value::String(rebased.to_string_lossy().into_owned());
        }
    }
    // Schema 19 can fall back to the original absolute paths if a copy loses
    // media. Only the copy's own files may be used. FilmCraft rebuilds its
    // fallback map on the next save, after the staged folder is published.
    if let Some(body) = project.get_mut("project").and_then(Value::as_object_mut) {
        body.remove("saved_media_paths");
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn args() -> Value {
        json!({"sourceRoot":"/library/a", "destinationRoot":"/library/b"})
    }

    #[test]
    fn rebases_sources_and_proxies_without_editing_text() {
        let mut doc = json!({"project":{"items":{
            "10":{"name":"/library/a/assets/scene.mp4","kind":{"Media":{
                "media":{"File":{"path":"/library/a/assets/scene.mp4"}},
                "proxy":{"File":{"path":"assets/proxy.mp4"}}
            }}},
            "12":{"kind":{"Media":{"media":{"File":{"path":"/library/a/overlays/label.png"}}}}},
            "17":{"kind":{"Media":{"media":{"Generator":{"Black":{}}}}}},
            "19":{"kind":{"Sequence":{"name":"/library/a/assets/scene.mp4"}}}
        }}});
        let mut expected = doc.clone();
        let items = &mut expected["project"]["items"];
        items["10"]["kind"]["Media"]["media"]["File"]["path"] =
            json!("/library/b/assets/scene.mp4");
        items["10"]["kind"]["Media"]["proxy"]["File"]["path"] =
            json!("/library/b/assets/proxy.mp4");
        items["12"]["kind"]["Media"]["media"]["File"]["path"] =
            json!("/library/b/overlays/label.png");
        apply(&mut doc, &args()).unwrap();
        assert_eq!(doc, expected);
    }

    #[test]
    fn v19_relocation_keeps_media_portable_and_drops_stale_absolute_fallbacks() {
        let mut doc = json!({"schema_version":19,"project":{
            "items":{"10":{"kind":{"Media":{
                "media":{"File":{"path":"assets/scene.mp4"}},
                "proxy":{"File":{"path":"/library/a/assets/proxy.mp4"}}
            }}}},
            "saved_media_paths":{
                "10":{"media":"/library/a/assets/scene.mp4","proxy":"/library/a/assets/proxy.mp4"},
                "99":{"media":"/old/removed.mp4"}
            }
        }});
        apply(&mut doc, &args()).unwrap();
        let media = &doc["project"]["items"]["10"]["kind"]["Media"];
        assert_eq!(media["media"]["File"]["path"], "assets/scene.mp4");
        assert_eq!(media["proxy"]["File"]["path"], "assets/proxy.mp4");
        assert!(doc["project"].get("saved_media_paths").is_none());
        // Staging and publication both run this transform.
        let staged = doc.clone();
        apply(&mut doc, &json!({"sourceRoot":"/library/b","destinationRoot":"/library/c"})).unwrap();
        assert_eq!(doc, staged);
    }

    #[test]
    fn rejects_outside_or_ambiguous_media() {
        for path in [
            "/library/ab/assets/scene.mp4",
            "/library/a/assets/../secrets",
            "assets/nested/file.mp4",
            "library.json",
            "../b/assets/scene.mp4",
            "overlays",
        ] {
            let mut doc = json!({"project":{"items":{"10":{"kind":{"Media":{
                "media":{"File":{"path":path}}
            }}}}}});
            assert!(apply(&mut doc, &args()).is_err(), "{path}");
        }
    }
}
