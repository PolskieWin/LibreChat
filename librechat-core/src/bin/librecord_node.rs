use std::path::PathBuf;
use std::sync::Arc;

use librechat_core::engine::LibreChatEngine;

fn main() -> Result<(), Box<dyn std::error::Error>> {
    let args: Vec<String> = std::env::args().collect();
    let data_dir = args
        .get(1)
        .map(PathBuf::from)
        .unwrap_or_else(|| PathBuf::from(".librecord-headless-node"));
    let passphrase = std::env::var("LIBRECORD_NODE_PIN")
        .unwrap_or_else(|_| "librecord-headless-node".to_string());

    let events = Arc::new(|ev: String| {
        eprintln!("[librecord-node] {ev}");
    });
    let engine = LibreChatEngine::initialize(&data_dir, events)?;
    let boot = engine.get_boot_state()?;
    if boot.has_identity {
        let state = engine.login_unlock(&passphrase)?;
        println!(
            "Headless node unlocked: @{} ({})",
            state.profile.as_ref().map(|p| p.username.as_str()).unwrap_or("node"),
            state.profile.as_ref().map(|p| p.node_id.as_str()).unwrap_or("")
        );
        println!("Ticket: {}", state.endpoint_ticket);
    } else {
        let signup = engine.sign_up(
            "headless_relay",
            "Termux Always-On Node",
            &passphrase,
            "node",
            "Always-on sovereign P2P peer node",
        )?;
        println!(
            "Headless node initialized: @{} ({})",
            signup.profile.username, signup.profile.node_id
        );
        println!("Ticket: {}", signup.endpoint_ticket);
    }

    if let Some(invite_url) = args.get(2) {
        match engine.accept_deep_link_invite(invite_url) {
            Ok(res) => println!("Synced invite ({}): {:?}", res.kind, res.server.map(|s| s.name)),
            Err(err) => eprintln!("Invite join failed: {err}"),
        }
    }

    println!("Running P2P mesh node. Press Ctrl+C to stop.");
    loop {
        std::thread::sleep(std::time::Duration::from_secs(60));
        let _ = engine.record_activity_pulse(60);
    }
}
