use crate::api::Result;

use theseus::minecraft_looks::{self, MinecraftLook};

/// Stores the wardrobe selection so the next launch can hand it to the game.
///
/// This is a plain app command rather than a plugin one: the app's own handler
/// needs no capability entry, and the wardrobe writes this on every cosmetic
/// change, so it must never be blocked by a missing permission.
#[tauri::command]
pub async fn save_minecraft_look(look: MinecraftLook) -> Result<String> {
    let state = theseus::State::get().await?;
    let path = minecraft_looks::save_minecraft_look(look, &state).await?;

    Ok(path.to_string_lossy().to_string())
}
