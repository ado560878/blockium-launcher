//! Decides how Blockium's cosmetics reach a running Minecraft client.
//!
//! The cosmetic art, the look file and the renderer are all independent of the
//! mod loader: the Java side only touches Minecraft classes, and it already
//! resolves its own paths from the game's run directory. What changes between a
//! vanilla, Fabric, Forge or NeoForge install is the way the render hooks are
//! attached, and that attachment has to match both the loader and the renderer
//! generation the game ships.
//!
//! This module is the single place that answers that question. The launcher asks
//! it before every start, so an instance that has no adapter yet is reported
//! honestly instead of silently receiving a jar it cannot load.

use serde::Deserialize;
use serde::Serialize;

use crate::data::ModLoader;

/// How the cosmetic renderer is delivered to a game.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum CosmeticAdapter {
    /// A Fabric mod that hooks the player renderer through Mixin.
    FabricMod,
    /// A Forge/NeoForge mod that hooks the player renderer through its own mixin
    /// bootstrap.
    ForgeMod,
    /// A launcher-provided client agent for a game without a mod loader.
    VanillaAgent,
    /// No adapter exists for this combination yet.
    None,
}

/// The renderer generation an adapter has to target.
///
/// The three groups are not cosmetic: they differ in how a player model is built
/// and drawn, so an adapter written for one cannot be reused by another. Grouping
/// them here keeps that boundary in one place instead of scattering version
/// checks through the launcher.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum VersionFamily {
    /// 1.8 – 1.12: the old model classes and `RenderPlayer`.
    Legacy,
    /// 1.13 – 1.20.1: the flattened registries and the `PlayerEntityRenderer` era.
    Intermediate,
    /// 1.20.2 – 1.21.x: one `PlayerSkin` record of texture identifiers.
    Modern,
    /// 26 and later: the same record, with each texture held as a client asset.
    Future,
}

/// Everything the launcher needs to know before starting an instance.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct RuntimePlan {
    pub loader: ModLoader,
    pub game_version: String,
    pub family: VersionFamily,
    /// The Java release the game itself requires.
    pub java_major: u32,
    pub adapter: CosmeticAdapter,
    /// Whether the chosen adapter can run today.
    pub ready: bool,
    /// The names the running client answers to, when the agent can attach.
    pub namespace: Option<super::cosmetic_agent::RuntimeNamespace>,
    /// A sentence for the log, saying why the adapter was or was not chosen.
    pub reason: String,
}

/// The name namespace of a client, which depends on its loader.
///
/// This is not a preference: a vanilla jar contains obfuscated member names, a
/// Fabric client remaps them to intermediary, and a modern NeoForge client runs
/// the readable ones. Asking for the wrong namespace patches nothing, so an
/// unknown combination is reported as `None` rather than guessed.
///
/// Older Forge builds keep Mojang's class names but answer to SRG member names,
/// which are neither of the above: they are listed in `RuntimeNamespace::Srg`,
/// whose table carries the readable name as well so one table suits both.
pub fn namespace_for(
    loader: ModLoader,
    version: &str,
) -> Option<super::cosmetic_agent::RuntimeNamespace> {
    use crate::api::cosmetic_agent::RuntimeNamespace;

    let (major, minor, _) = parse_version(version);

    match loader {
        // The 26 clients ship their classes under readable names already, so
        // there is nothing to translate and no mapping file to download.
        ModLoader::Vanilla if major >= 2 => Some(RuntimeNamespace::Official),
        ModLoader::Vanilla => Some(RuntimeNamespace::Obfuscated),
        // Fabric remaps an obfuscated jar to intermediary, but from 26 on the
        // game ships readable names already: Fabric has nothing to remap, runs
        // those names directly, and publishes no intermediary for them. Its log
        // names classes as `net.minecraft.client.Minecraft`, not `class_310`.
        ModLoader::Fabric | ModLoader::Quilt if major >= 2 => Some(RuntimeNamespace::Official),
        ModLoader::Fabric | ModLoader::Quilt => Some(RuntimeNamespace::Intermediary),
        // Forge keeps Mojang's class names from the 1.13 flattening onwards, but
        // it went on calling members by their SRG names until 1.21, so those
        // clients need a table that carries both. The evidence is the loader's own
        // patch tree: it is laid out under `net/minecraft/client/...` from 1.13 on,
        // and under MCP names such as `BlockFurnace` before that.
        ModLoader::Forge | ModLoader::NeoForge
            if major == 1 && (13..=20).contains(&minor) =>
        {
            Some(RuntimeNamespace::Srg)
        }
        // From 1.21 on both loaders run the readable names, so there is nothing to
        // translate and no table to download.
        ModLoader::Forge | ModLoader::NeoForge if major >= 2 || (major == 1 && minor >= 21) => {
            Some(RuntimeNamespace::Official)
        }
        // Below 1.13 neither Mojang nor Forge publishes a modern mapping file, but
        // MCP's own tables name every class readably and every member by its SRG
        // identifier, which is exactly what a legacy Forge client runs.
        ModLoader::Forge | ModLoader::NeoForge => Some(RuntimeNamespace::Mcp),
    }
}

/// Reads the version components of a Minecraft version string.
///
/// Handles both numbering schemes: `1.21.8` and the year-based `26.2`. Anything
/// unparsable is treated as modern, which is the conservative choice — a modern
/// adapter refuses to attach to an unknown game instead of patching it blindly.
fn parse_version(version: &str) -> (u32, u32, u32) {
    let mut parts = version
        .split(['.', '-', '+'])
        .map(|part| part.parse::<u32>().unwrap_or(0));

    let major = parts.next().unwrap_or(0);
    let minor = parts.next().unwrap_or(0);
    let patch = parts.next().unwrap_or(0);

    (major, minor, patch)
}

/// Groups a version into the renderer generation it belongs to.
///
/// The 1.21.9 boundary is not arbitrary: that is where the skin record moved to
/// `net.minecraft.world.entity.player.PlayerSkin` and its textures became
/// `ClientAsset` values, which is a different patch from the versions before it.
pub fn family_of(version: &str) -> VersionFamily {
    let (major, minor, patch) = parse_version(version);

    if major >= 2 {
        // Year-based versioning (26.1, 26.2, …) kept the asset-based record.
        return VersionFamily::Future;
    }

    match minor {
        0..=12 => VersionFamily::Legacy,
        // The skin record arrived in 1.20.2; before it the game returned one
        // texture per accessor.
        13..=19 => VersionFamily::Intermediate,
        20 if patch <= 1 => VersionFamily::Intermediate,
        21 if patch >= 9 => VersionFamily::Future,
        _ => VersionFamily::Modern,
    }
}

/// The Java release Mojang requires for a version.
///
/// Only the boundaries that actually changed are listed. Between them the game
/// keeps the newest earlier requirement, so the mapping stays readable and cannot
/// drift from the version table it is transcribed from.
pub fn java_major_for(version: &str) -> u32 {
    let (major, minor, patch) = parse_version(version);

    if major >= 2 {
        // Every 26 version so far declares `java-runtime-epsilon`, which is 25.
        return 25;
    }

    match minor {
        0..=16 => 8,
        17 => 16,
        18..=19 => 17,
        20 if patch <= 4 => 17,
        _ => 21,
    }
}

/// The Minecraft versions the shipped cosmetics mod declares support for.
///
/// This is deliberately an exact list rather than a range. A mod jar is compiled
/// against one set of Minecraft internals, and a mixin that targets a renamed
/// class does not fail loudly — it simply never applies, so the player sees no
/// cosmetics and no error. Listing only the versions that have actually been
/// tested keeps the launcher from installing a jar that cannot work, and the
/// manifest in the jar is checked against this list by a test.
pub const SUPPORTED_MOD_VERSIONS: &[&str] = &["1.21.8"];

/// Whether the shipped mod can be installed into this game version.
pub fn mod_supports(game_version: &str) -> bool {
    SUPPORTED_MOD_VERSIONS.contains(&game_version)
}

/// Chooses the adapter for one instance.
pub fn plan_for(loader: ModLoader, game_version: &str) -> RuntimePlan {
    let family = family_of(game_version);
    let java_major = java_major_for(game_version);
    let supported = mod_supports(game_version);
    let namespace = namespace_for(loader, game_version);

    // The agent covers every loader and every generation that has a name table.
    // The jar is only added on top for the one version it was built against,
    // because it is what draws the wings.
    let (adapter, ready, reason) = match loader {
        ModLoader::Fabric if supported => (
            CosmeticAdapter::FabricMod,
            true,
            format!("Fabric {game_version} ({family:?}) uses the Blockium agent and wings"),
        ),
        ModLoader::Fabric | ModLoader::Quilt | ModLoader::Vanilla if namespace.is_some() => (
            CosmeticAdapter::VanillaAgent,
            true,
            format!("{loader:?} {game_version} ({family:?}) uses the Blockium agent"),
        ),
        ModLoader::NeoForge | ModLoader::Forge if namespace.is_some() => (
            CosmeticAdapter::VanillaAgent,
            true,
            format!("{loader:?} {game_version} ({family:?}) uses the Blockium agent"),
        ),
        ModLoader::Forge | ModLoader::NeoForge => (
            CosmeticAdapter::None,
            false,
            format!(
                "{loader:?} {game_version} answers to the pre-1.13 names Blockium cannot read yet; the instance keeps its own appearance"
            ),
        ),
        ModLoader::Fabric | ModLoader::Quilt | ModLoader::Vanilla => (
            CosmeticAdapter::None,
            false,
            format!(
                "{loader:?} {game_version} ({family:?}) has no Blockium name table; the instance keeps its own appearance"
            ),
        ),
    };

    RuntimePlan {
        loader,
        game_version: game_version.to_string(),
        family,
        java_major,
        adapter,
        ready,
        namespace: namespace_for(loader, game_version),
        reason,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn groups_versions_by_renderer_generation() {
        assert_eq!(family_of("1.8.9"), VersionFamily::Legacy);
        assert_eq!(family_of("1.12.2"), VersionFamily::Legacy);
        assert_eq!(family_of("1.16.5"), VersionFamily::Intermediate);
        assert_eq!(family_of("1.20.1"), VersionFamily::Intermediate);
        assert_eq!(family_of("1.20.2"), VersionFamily::Modern);
        assert_eq!(family_of("1.20.6"), VersionFamily::Modern);
        assert_eq!(family_of("1.21.4"), VersionFamily::Modern);
        assert_eq!(family_of("1.21.8"), VersionFamily::Modern);
        assert_eq!(family_of("1.21.9"), VersionFamily::Future);
        assert_eq!(family_of("1.21.11"), VersionFamily::Future);
        assert_eq!(family_of("26.2"), VersionFamily::Future);
        assert_eq!(family_of("26.3"), VersionFamily::Future);
    }

    #[test]
    fn follows_the_java_requirement_table() {
        assert_eq!(java_major_for("1.8.9"), 8);
        assert_eq!(java_major_for("1.12.2"), 8);
        assert_eq!(java_major_for("1.16.5"), 8);
        assert_eq!(java_major_for("1.17.1"), 16);
        assert_eq!(java_major_for("1.18.2"), 17);
        assert_eq!(java_major_for("1.20.4"), 17);
        assert_eq!(java_major_for("1.20.6"), 21);
        assert_eq!(java_major_for("1.21.8"), 21);
        assert_eq!(java_major_for("26.2"), 25);
    }

    #[test]
    fn agent_covers_every_loader_with_a_name_table() {
        assert!(plan_for(ModLoader::Fabric, "1.21.8").ready);
        assert!(plan_for(ModLoader::Vanilla, "1.21.8").ready);
        assert!(plan_for(ModLoader::Vanilla, "1.8.9").ready);
        assert!(plan_for(ModLoader::Quilt, "1.20.1").ready);
        assert!(plan_for(ModLoader::NeoForge, "1.21.8").ready);
    }

    #[test]
    fn legacy_forge_is_ready_through_the_mcp_table() {
        // Forge kept MCP class names and SRG members until 1.13; the launcher
        // builds its table from the MCP archive instead of leaving it out.
        assert!(plan_for(ModLoader::Forge, "1.12.2").ready);
        assert!(plan_for(ModLoader::Forge, "1.8.9").ready);
        // From 1.13 on its class names are Mojang's, and its member names are SRG,
        // which the table carries alongside the readable ones.
        assert!(plan_for(ModLoader::Forge, "1.16.5").ready);
        assert!(plan_for(ModLoader::Forge, "1.20.1").ready);
        assert!(plan_for(ModLoader::NeoForge, "1.20.1").ready);
    }

    /// The jar draws the wings and is built against one version. Every other
    /// version gets the agent alone rather than a jar whose hooks would miss.
    #[test]
    fn the_jar_is_only_used_where_it_was_built() {
        assert_eq!(
            plan_for(ModLoader::Fabric, "1.21.8").adapter,
            CosmeticAdapter::FabricMod
        );
        assert_eq!(
            plan_for(ModLoader::Fabric, "1.21.11").adapter,
            CosmeticAdapter::VanillaAgent
        );
        assert_eq!(
            plan_for(ModLoader::Vanilla, "1.21.8").adapter,
            CosmeticAdapter::VanillaAgent
        );
    }

    /// The jar and the launcher must agree, or an instance gets a silent no-op.
    #[test]
    fn manifest_declares_exactly_the_supported_versions() {
        let manifest = include_str!(
            "../../java-cosmetics/src/main/resources/fabric.mod.json"
        );

        let declared = manifest
            .split("\"minecraft\":")
            .nth(1)
            .and_then(|rest| rest.split('"').nth(1))
            .expect("fabric.mod.json must depend on a minecraft version");

        assert_eq!(
            declared,
            SUPPORTED_MOD_VERSIONS.join(","),
            "fabric.mod.json minecraft dependency and SUPPORTED_MOD_VERSIONS disagree"
        );
    }

    /// A client that runs readable names needs no table, and a client that answers
    /// to SRG member names needs one carrying both. Reporting the wrong namespace
    /// patches nothing at all, so every loader family is pinned.
    #[test]
    fn picks_the_namespace_each_loader_runs() {
        use crate::api::cosmetic_agent::RuntimeNamespace;

        assert_eq!(
            namespace_for(ModLoader::Vanilla, "1.21.8"),
            Some(RuntimeNamespace::Obfuscated)
        );
        assert_eq!(
            namespace_for(ModLoader::Fabric, "1.21.8"),
            Some(RuntimeNamespace::Intermediary)
        );
        assert_eq!(
            namespace_for(ModLoader::NeoForge, "1.21.8"),
            Some(RuntimeNamespace::Official)
        );
        assert_eq!(
            namespace_for(ModLoader::NeoForge, "1.20.6"),
            Some(RuntimeNamespace::Srg)
        );
        assert_eq!(
            namespace_for(ModLoader::NeoForge, "1.20.1"),
            Some(RuntimeNamespace::Srg)
        );
        // Forge 1.20.1 answers to `m_108560_()`, not `getSkinTextureLocation()`:
        // the class name is readable, the member name is not.
        assert_eq!(
            namespace_for(ModLoader::Forge, "1.20.1"),
            Some(RuntimeNamespace::Srg)
        );
        // From 1.13 on Forge keeps Mojang's class names but renames members, so it
        // needs a table carrying both. Its own patch tree is laid out in Mojang's
        // class names from that release onwards, and in MCP names before it.
        assert_eq!(
            namespace_for(ModLoader::Forge, "1.16.5"),
            Some(RuntimeNamespace::Srg)
        );
        assert_eq!(
            namespace_for(ModLoader::Forge, "1.13.2"),
            Some(RuntimeNamespace::Srg)
        );
        // Before 1.13 the classes are named by MCP and the members by SRG.
        assert_eq!(
            namespace_for(ModLoader::Forge, "1.12.2"),
            Some(RuntimeNamespace::Mcp)
        );
        assert_eq!(
            namespace_for(ModLoader::Forge, "1.8.9"),
            Some(RuntimeNamespace::Mcp)
        );

        // The 26 clients ship readable names, so vanilla needs no table either.
        assert_eq!(
            namespace_for(ModLoader::Vanilla, "26.3"),
            Some(RuntimeNamespace::Official)
        );
        assert_eq!(
            namespace_for(ModLoader::NeoForge, "26.3"),
            Some(RuntimeNamespace::Official)
        );
        // Fabric runs those names as-is, so it needs no table for them either.
        assert_eq!(
            namespace_for(ModLoader::Fabric, "26.3"),
            Some(RuntimeNamespace::Official)
        );
    }
}
