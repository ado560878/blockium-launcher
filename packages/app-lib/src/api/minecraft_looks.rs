//! Bridges the wardrobe selection into Minecraft.
//!
//! The launcher and the game are separate processes, so the only reliable way to
//! hand a look to the game is a file it reads itself. This module writes that file
//! and keeps the Blockium cosmetics mod next to it, which is what makes a skin, a
//! cape or a pair of wings show up in singleplayer without any server support.

use std::path::{Path, PathBuf};

use serde::{Deserialize, Serialize};

use crate::State;

/// The mod jar that draws the look, embedded so a launch never needs the network.
const COSMETICS_JAR: &[u8] =
    include_bytes!("../../java-cosmetics/blockium-cosmetics.jar");

/// File name of the launcher-managed mod inside an instance's `mods` folder.
///
/// Public because the content scanner uses it to keep the launcher's own
/// component out of the instance's mod list: the cosmetics renderer is part of
/// Blockium, not something the player installed.
pub const COSMETICS_FILE: &str = "blockium-cosmetics.jar";
const LOOK_DIR: &str = "blockium";

const LOOK_FILE: &str = "look.json";

/// One cosmetic texture the game should draw.
///
/// The frontend hands over the same PNG payloads the preview renders, so the game
/// and the wardrobe always agree on the pixels.
#[derive(Debug, Default, Clone, Deserialize, Serialize)]
#[serde(rename_all = "camelCase", default)]
pub struct MinecraftLook {
    /// The player name the look belongs to.
    pub player: String,
    /// A 64x64 or 64x32 skin PNG, base64 encoded.
    pub skin: Option<String>,
    /// Whether the skin uses the slim arm model.
    pub slim: bool,
    /// A 64x32 cape PNG, base64 encoded.
    pub cape: Option<String>,
    /// A 128x128 wing atlas PNG, base64 encoded.
    pub wings: Option<String>,
    /// Whether the wings start open.
    pub wings_open: bool,
    /// How fast the wings beat.
    pub wing_speed: f32,
}

impl MinecraftLook {
    /// Whether the look would draw anything at all.
    #[must_use]
    pub fn is_empty(&self) -> bool {
        self.skin.is_none() && self.cape.is_none() && self.wings.is_none()
    }
}

/// Remembers the look for the next launch and returns where it was stored.
pub async fn save_minecraft_look(
    look: MinecraftLook,
    state: &State,
) -> crate::Result<PathBuf> {
    let path = look_path(state);
    let dir = path
        .parent()
        .ok_or_else(|| {
            crate::ErrorKind::InputError("look path has no parent".to_string())
        })?
        .to_path_buf();
    crate::util::io::create_dir_all(&dir).await?;

    let json = serde_json::to_vec_pretty(&look)?;
    crate::util::io::write(&path, &json).await?;

    Ok(path)
}

/// Installs the cosmetics mod and the look file into a Fabric instance.
///
/// Only Fabric instances get the mod: the jar is a Fabric mod, and dropping it
/// into a Forge or vanilla instance would either be ignored or crash the game.
pub async fn install_cosmetics(instance_path: &Path, state: &State) -> crate::Result<()> {
    let look = read_saved_look(state).await.unwrap_or_default();

    let config_dir = instance_path.join("config").join(LOOK_DIR);
    crate::util::io::create_dir_all(&config_dir).await?;

    let json = serde_json::to_vec_pretty(&look)?;
    crate::util::io::write(config_dir.join(LOOK_FILE), &json).await?;

    let mods_dir = instance_path.join("mods");
    crate::util::io::create_dir_all(&mods_dir).await?;
    crate::util::io::write(mods_dir.join(COSMETICS_FILE), COSMETICS_JAR).await?;

    Ok(())
}

/// Removes the cosmetics mod from an instance that no adapter supports.
///
/// The jar is compiled against one Minecraft version, and Fabric will not load it
/// into another. Leaving it behind after a version change would make the loader
/// report an incompatible mod, so the launcher takes its own file back out
/// instead. User-installed mods are never touched: only the file this launcher
/// owns is removed.
pub async fn remove_cosmetics(instance_path: &Path) -> crate::Result<()> {
    let jar = instance_path.join("mods").join(COSMETICS_FILE);

    if crate::util::io::metadata(&jar).await.is_ok() {
        crate::util::io::remove_file(&jar).await?;
    }

    Ok(())
}

/// Reads back the look stored by the last save, ignoring a missing file.
async fn read_saved_look(state: &State) -> Option<MinecraftLook> {
    let bytes = crate::util::io::read(look_path(state)).await.ok()?;
    serde_json::from_slice(&bytes).ok()
}

/// Where the launcher keeps the pending look between a wardrobe change and a launch.
pub fn look_path(state: &State) -> PathBuf {
    state
        .directories
        .instance_data_dir()
        .join(LOOK_DIR)
        .join(LOOK_FILE)
}

/// Strips a `data:` URL down to the bare base64 payload the mod decodes.
///
/// Returns `None` when the payload is not valid base64, so a broken texture is
/// dropped instead of being handed to the game as garbage.
#[must_use]
pub fn encode_texture(texture: &str) -> Option<String> {
    let payload = texture
        .split_once("base64,")
        .map_or(texture, |(_, rest)| rest)
        .trim();

    if payload.is_empty() {
        return None;
    }

    base64_decode(payload)?;
    Some(payload.to_string())
}

fn base64_decode(payload: &str) -> Option<Vec<u8>> {
    use base64::Engine;
    base64::engine::general_purpose::STANDARD.decode(payload).ok()
}
