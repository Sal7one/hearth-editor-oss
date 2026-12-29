//! The bridge's own record of what reached the engines, kept in Rust so that no Kotlin code can
//! write it. Each preview, apply and execute call is noted with the commands it carried, how long
//! it took, whether the engine accepted it and the session revision after it. Commands can also be
//! switched off here: the bridge then refuses them before any engine sees them, which is how a
//! person checks that a feature in the app really depends on the engine.
use super::*;
use std::collections::{BTreeSet, VecDeque};
use std::sync::OnceLock;
use std::time::{Instant, SystemTime, UNIX_EPOCH};

const KEPT: usize = 400;

struct Call {
    at_ms: u64,
    engine: &'static str,
    method: &'static str,
    commands: Vec<String>,
    ok: bool,
    micros: u64,
    revision: Option<u64>,
    message: Option<String>,
}

fn calls() -> &'static Mutex<VecDeque<Call>> {
    static CALLS: OnceLock<Mutex<VecDeque<Call>>> = OnceLock::new();
    CALLS.get_or_init(|| Mutex::new(VecDeque::with_capacity(KEPT)))
}

fn switched() -> &'static Mutex<BTreeSet<String>> {
    static OFF: OnceLock<Mutex<BTreeSet<String>>> = OnceLock::new();
    OFF.get_or_init(|| Mutex::new(BTreeSet::new()))
}

fn keep(call: Call) {
    let mut list = lock(calls());
    if list.len() == KEPT { list.pop_front(); }
    list.push_back(call);
}

/// The command ids in a draft, or none when it does not parse (the call itself then reports why).
pub(crate) fn ids(raw: &str) -> Vec<String> {
    edits(raw).map(|list| list.into_iter().map(|e| e.id).collect()).unwrap_or_default()
}

/// Runs one bridge call, refusing it when a command is switched off, and records the outcome.
/// `revision` is read after `run` returns, once the session lock has been released.
pub(crate) fn logged<T>(
    engine: &'static str,
    method: &'static str,
    commands: Vec<String>,
    revision: impl FnOnce() -> Option<u64>,
    run: impl FnOnce() -> Result<T>,
) -> Result<T> {
    let at_ms = SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_millis() as u64).unwrap_or(0);
    let off = { let set = lock(switched()); commands.iter().find(|id| set.contains(*id)).cloned() };
    if let Some(id) = off {
        let message = format!("“{id}” is switched off in the engine bridge, so the engine did not run it");
        keep(Call { at_ms, engine, method, commands, ok: false, micros: 0, revision: None, message: Some(message.clone()) });
        return Err(error(message));
    }
    let started = Instant::now();
    let result = run();
    let micros = started.elapsed().as_micros().min(u64::MAX as u128) as u64;
    let message = result.as_ref().err().map(|e| e.to_string().chars().take(300).collect());
    keep(Call { at_ms, engine, method, commands, ok: result.is_ok(), micros, revision: revision(), message });
    result
}

/// The most recent calls, oldest first, as JSON.
#[uniffi::export]
pub fn engine_calls() -> String {
    let list = lock(calls());
    let items: Vec<Value> = list.iter().map(|c| json!({
        "at": c.at_ms, "engine": c.engine, "method": c.method, "commands": c.commands,
        "ok": c.ok, "micros": c.micros, "revision": c.revision, "message": c.message,
    })).collect();
    Value::Array(items).to_string()
}

/// Replaces the set of switched-off command ids. An empty list switches everything back on.
#[uniffi::export]
pub fn set_switched_off(ids: Vec<String>) {
    let mut set = lock(switched());
    set.clear();
    set.extend(ids.into_iter().filter(|id| !id.is_empty() && id.len() <= 256));
}

#[uniffi::export]
pub fn switched_off_commands() -> Vec<String> {
    lock(switched()).iter().cloned().collect()
}
