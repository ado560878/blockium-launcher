//! Hands the cosmetics agent to a Minecraft client.
//!
//! The wardrobe has to reach the game no matter how the player started it:
//! vanilla has no mod loader at all, Forge and NeoForge read their own mod
//! format, Fabric and Quilt read another, and that format changed several times
//! between 1.8 and the year-based versions. A jar dropped into `mods` therefore
//! covers only one loader at one version.
//!
//! A JVM agent covers all of them, because the launcher is the process that
//! builds the command line. This module
//!
//! 1. writes the agent jar out of the executable,
//! 2. resolves the class names of the exact client being started, and
//! 3. returns the `-javaagent` arguments that attach both.
//!
//! Only class names are translated. Members are found at run time by their
//! shape — "the static method on this class that takes an input stream and
//! returns an image" — because a name-based lookup needs a fresh table for every
//! loader and every game version, while a shape survives all of them.

use std::collections::HashMap;
use std::path::{Path, PathBuf};

use serde::{Deserialize, Serialize};

use crate::State;

/// The agent jar, embedded so a launch never needs the network.
const AGENT_JAR: &[u8] = include_bytes!("../../java-agent/blockium-agent.jar");

/// The names the runtime uses for Minecraft classes.
///
/// These are not interchangeable. A vanilla client runs the obfuscated names,
/// Fabric remaps them to intermediary, and modern NeoForge runs the readable
/// ones. The launcher has to know which, because the agent has to ask for the
/// right one.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum RuntimeNamespace {
    /// Obfuscated names, as shipped by Mojang.
    Obfuscated,
    /// Fabric's stable intermediary names.
    Intermediary,
    /// Readable names. NeoForge from 1.20.5 runs these directly.
    Official,
    /// Readable class names with SRG member names, which is what Forge 1.17 to
    /// 1.20.1 runs: `AbstractClientPlayer.m_108560_()` is
    /// `getSkinTextureLocation` wearing its build-time name.
    Srg,
    /// Readable MCP class names with SRG member names, which is what Forge 1.8
    /// to 1.12 runs: `net.minecraft.client.entity.AbstractClientPlayer.func_110311_f()`.
    Mcp,
}

impl RuntimeNamespace {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Obfuscated => "obfuscated",
            Self::Intermediary => "intermediary",
            Self::Official => "official",
            Self::Srg => "srg",
            Self::Mcp => "mcp",
        }
    }
}

/// Everything the launcher needs to attach the agent to one launch.
#[derive(Debug, Clone)]
pub struct AgentLaunch {
    /// Absolute path of the agent jar.
    pub jar: PathBuf,
    /// Absolute path of the resolved class table, when the client needs one.
    pub mappings: Option<PathBuf>,
    /// The namespace that table translates into.
    pub namespace: RuntimeNamespace,
}

impl AgentLaunch {
    /// The JVM arguments that attach the agent, in front of the game's own.
    pub fn jvm_args(&self, version: &str, loader: &str, look: &Path) -> Vec<String> {
        let mut args = vec![format!("-javaagent:{}", self.jar.display())];

        if let Some(mappings) = &self.mappings {
            args.push(format!("-Dblockium.mappings={}", mappings.display()));
        }

        args.push(format!("-Dblockium.namespace={}", self.namespace.as_str()));
        args.push(format!("-Dblockium.version={version}"));
        args.push(format!("-Dblockium.loader={loader}"));
        args.push(format!("-Dblockium.look={}", look.display()));
        // The site the agent reads other Blockium users' published looks from.
        args.push(format!(
            "-Dblockium.site={}",
            crate::state::blockium_site_origin()
        ));

        args
    }
}

/// Cached paths for everything this module writes.
fn blockium_dir(state: &State) -> PathBuf {
    state.directories.metadata_dir().join("blockium")
}

/// Writes the agent jar next to the other metadata, replacing a stale copy.
///
/// The bytes are compared rather than the version: a development build changes
/// the jar without changing its version, and launching a game with yesterday's
/// agent is exactly the kind of bug that looks like a rendering failure.
pub async fn ensure_agent(state: &State) -> crate::Result<PathBuf> {
    let dir = blockium_dir(state);
    crate::util::io::create_dir_all(&dir).await?;

    let path = dir.join("blockium-agent.jar");

    let current = crate::util::io::read(&path).await.ok();
    if current.as_deref() != Some(AGENT_JAR) {
        crate::util::io::write(&path, AGENT_JAR).await?;
    }

    Ok(path)
}

/// The only classes the agent reasons about.
///
/// Publishing every class in the game would mean writing a ten-megabyte table on
/// the first launch of each version for no benefit: the agent reaches these nine
/// and nothing else. Keeping the list explicit also makes it obvious what a
/// version bump has to keep working.
const NEEDED_CLASSES: &[&str] = &[
    "net.minecraft.client.player.AbstractClientPlayer",
    // The same class before 1.13 moved it. Without this name a legacy launch has
    // no class to patch, and the cosmetics never appear.
    "net.minecraft.client.entity.AbstractClientPlayer",
    "net.minecraft.client.Minecraft",
    "net.minecraft.client.renderer.entity.player.PlayerRenderer",
    "net.minecraft.client.resources.PlayerSkin",
    "net.minecraft.resources.ResourceLocation",
    // The identifier type under its pre-1.13 package.
    "net.minecraft.util.ResourceLocation",
    // And under the name the 26 versions gave it.
    "net.minecraft.resources.Identifier",
    // The 26 skin record and the asset wrappers that replaced bare textures.
    "net.minecraft.world.entity.player.PlayerSkin",
    "net.minecraft.core.ClientAsset$Texture",
    "net.minecraft.core.ClientAsset$ResourceTexture",
    "net.minecraft.client.renderer.texture.TextureManager",
    "net.minecraft.client.renderer.texture.AbstractTexture",
    "net.minecraft.client.renderer.texture.DynamicTexture",
    "com.mojang.blaze3d.platform.NativeImage",
    // The renderer the cosmetic wings are injected into, and the values its
    // render method is handed: the render state that names the player, the pose
    // stack and the buffer source the game is drawing into.
    "net.minecraft.client.renderer.entity.LivingEntityRenderer",
    "net.minecraft.client.renderer.entity.state.LivingEntityRenderState",
    "net.minecraft.client.renderer.entity.state.PlayerRenderState",
    "com.mojang.blaze3d.vertex.PoseStack",
    "net.minecraft.client.renderer.MultiBufferSource",
    "net.minecraft.client.renderer.RenderType",
    "net.minecraft.client.renderer.texture.OverlayTexture",
    // The player model and the model part tree the wing rig is built from.
    "net.minecraft.client.model.EntityModel",
    "net.minecraft.client.model.HumanoidModel",
    "net.minecraft.client.model.geom.ModelPart",
    "net.minecraft.client.model.geom.ModelPart$Cube",
    // 1.21.9 and later renamed the render state the wing hook identifies the
    // local player through, and moved the render type factories beside it.
    "net.minecraft.client.renderer.entity.state.AvatarRenderState",
    "net.minecraft.client.renderer.entity.state.EntityRenderState",
    "net.minecraft.client.renderer.rendertype.RenderType",
    "net.minecraft.client.renderer.rendertype.RenderTypes",
    "net.minecraft.client.renderer.OrderedSubmitNodeCollector",
    "net.minecraft.world.entity.Entity",
    // The interface that declares `getId`. Fabric renames an override of an
    // interface method with the interface's mapping even when the class itself
    // has no entry, so the interface is the reliable place to learn that name.
    "net.minecraft.world.level.entity.EntityAccess",
    // 1.8 – 1.12 draw in immediate mode through a mutable renderer tree.
    "net.minecraft.client.renderer.entity.RendererLivingEntity",
    "net.minecraft.client.renderer.entity.RenderPlayer",
    "net.minecraft.client.model.ModelBase",
    "net.minecraft.client.model.ModelBiped",
    "net.minecraft.client.model.ModelRenderer",
    "net.minecraft.client.renderer.GlStateManager",
    // The name the 26 versions gave the player renderer.
    "net.minecraft.client.renderer.entity.player.AvatarRenderer",
];

/// The only members the agent calls, by owner and readable name.
const NEEDED_METHODS: &[(&str, &str)] = &[
    ("net.minecraft.client.Minecraft", "getInstance"),
    ("net.minecraft.client.Minecraft", "getTextureManager"),
    (
        "net.minecraft.client.renderer.texture.TextureManager",
        "register",
    ),
    (
        "net.minecraft.client.renderer.texture.TextureManager",
        "getTexture",
    ),
    // 1.8 – 1.12 register a texture by name and hand back its identifier.
    (
        "net.minecraft.client.renderer.texture.TextureManager",
        "getDynamicTextureLocation",
    ),
    (
        "net.minecraft.client.renderer.texture.AbstractTexture",
        "setFilter",
    ),
    (
        "net.minecraft.client.renderer.texture.AbstractTexture",
        "setBlurMipmap",
    ),
    ("com.mojang.blaze3d.platform.NativeImage", "read"),
    (
        "net.minecraft.resources.ResourceLocation",
        "fromNamespaceAndPath",
    ),
    (
        "net.minecraft.resources.Identifier",
        "fromNamespaceAndPath",
    ),
    // The single skin accessor of a 26 client, whose record moved package.
    ("net.minecraft.client.player.AbstractClientPlayer", "getSkin"),
    // 1.13 – 1.20.1 exposes one accessor per texture, plus a model name and a
    // cape flag the renderer checks before drawing anything.
    (
        "net.minecraft.client.player.AbstractClientPlayer",
        "getSkinTextureLocation",
    ),
    (
        "net.minecraft.client.player.AbstractClientPlayer",
        "getCloakTextureLocation",
    ),
    (
        "net.minecraft.client.player.AbstractClientPlayer",
        "getModelName",
    ),
    (
        "net.minecraft.client.player.AbstractClientPlayer",
        "isCapeLoaded",
    ),
    // 1.8 – 1.12 used shorter names for the same three accessors, on the class
    // under its pre-1.13 package.
    (
        "net.minecraft.client.entity.AbstractClientPlayer",
        "getLocationSkin",
    ),
    (
        "net.minecraft.client.entity.AbstractClientPlayer",
        "getLocationCape",
    ),
    (
        "net.minecraft.client.entity.AbstractClientPlayer",
        "getSkinType",
    ),
    // The renderer and model members the wing hook uses.
    (
        "net.minecraft.client.renderer.entity.LivingEntityRenderer",
        "getModel",
    ),
    (
        "net.minecraft.client.model.geom.ModelPart",
        "translateAndRotate",
    ),
    ("net.minecraft.client.model.geom.ModelPart", "render"),
    ("com.mojang.blaze3d.vertex.PoseStack", "pushPose"),
    ("com.mojang.blaze3d.vertex.PoseStack", "popPose"),
    ("com.mojang.blaze3d.vertex.PoseStack", "translate"),
    ("com.mojang.blaze3d.vertex.PoseStack", "scale"),
    (
        "net.minecraft.client.renderer.MultiBufferSource",
        "getBuffer",
    ),
    (
        "net.minecraft.client.renderer.RenderType",
        "entityCutoutNoCull",
    ),
    // 1.21.9 and later build the wing render type from `RenderTypes` and submit
    // the rig to the node collector.
    (
        "net.minecraft.client.renderer.rendertype.RenderTypes",
        "entityCutout",
    ),
    (
        "net.minecraft.client.renderer.OrderedSubmitNodeCollector",
        "submitModelPart",
    ),
    ("net.minecraft.world.entity.Entity", "getId"),
    ("net.minecraft.world.level.entity.EntityAccess", "getId"),
    // The model part tree of 1.16.x has no list constructor, so the rig is
    // assembled from an empty part, its cube list and its child setter.
    ("net.minecraft.client.model.geom.ModelPart", "addChild"),
    // 1.8 – 1.12 immediate-mode renderer members.
    (
        "net.minecraft.client.renderer.entity.RendererLivingEntity",
        "getMainModel",
    ),
    ("net.minecraft.client.model.ModelRenderer", "render"),
    ("net.minecraft.client.model.ModelRenderer", "addBox"),
    ("net.minecraft.client.model.ModelRenderer", "addChild"),
    ("net.minecraft.client.renderer.GlStateManager", "pushMatrix"),
    ("net.minecraft.client.renderer.GlStateManager", "popMatrix"),
    ("net.minecraft.client.renderer.GlStateManager", "translate"),
    ("net.minecraft.client.renderer.GlStateManager", "rotate"),
    ("net.minecraft.client.renderer.GlStateManager", "scale"),
    ("net.minecraft.client.renderer.GlStateManager", "color"),
    (
        "net.minecraft.client.renderer.texture.TextureManager",
        "bindTexture",
    ),
];

/// The only fields the agent reads, by owner and readable name.
const NEEDED_FIELDS: &[(&str, &str)] = &[
    ("net.minecraft.client.Minecraft", "player"),
    // Before 1.13 the local player lives in `thePlayer`.
    ("net.minecraft.client.Minecraft", "thePlayer"),
    // The torso the wings hang off, the player name on the render state, and the
    // part pose fields the wing plates are posed through.
    ("net.minecraft.client.model.HumanoidModel", "body"),
    (
        "net.minecraft.client.renderer.entity.state.PlayerRenderState",
        "name",
    ),
    ("net.minecraft.client.model.geom.ModelPart", "x"),
    ("net.minecraft.client.model.geom.ModelPart", "y"),
    ("net.minecraft.client.model.geom.ModelPart", "z"),
    ("net.minecraft.client.model.geom.ModelPart", "xRot"),
    ("net.minecraft.client.model.geom.ModelPart", "yRot"),
    ("net.minecraft.client.model.geom.ModelPart", "zRot"),
    ("net.minecraft.client.model.geom.ModelPart", "xTexSize"),
    ("net.minecraft.client.model.geom.ModelPart", "yTexSize"),
    ("net.minecraft.client.model.geom.ModelPart", "cubes"),
    // The 1.21.9+ render state carries the entity id, and the packed light lives
    // on the common entity render state it extends.
    (
        "net.minecraft.client.renderer.entity.state.AvatarRenderState",
        "id",
    ),
    (
        "net.minecraft.client.renderer.entity.state.EntityRenderState",
        "lightCoords",
    ),
    // 1.8 – 1.12 model renderer members of the wing rig.
    // 1.7.10 has no `getMainModel`; the renderer keeps its model in this field.
    (
        "net.minecraft.client.renderer.entity.RendererLivingEntity",
        "mainModel",
    ),
    ("net.minecraft.client.model.ModelBiped", "bipedBody"),
    ("net.minecraft.client.model.ModelRenderer", "rotationPointX"),
    ("net.minecraft.client.model.ModelRenderer", "rotationPointY"),
    ("net.minecraft.client.model.ModelRenderer", "rotationPointZ"),
    ("net.minecraft.client.model.ModelRenderer", "rotateAngleX"),
    ("net.minecraft.client.model.ModelRenderer", "rotateAngleY"),
    ("net.minecraft.client.model.ModelRenderer", "rotateAngleZ"),
    ("net.minecraft.client.model.ModelRenderer", "textureWidth"),
    ("net.minecraft.client.model.ModelRenderer", "textureHeight"),
    // Every box of a part is unwrapped from the part's own atlas offset, so a
    // box that reads from another spot of the atlas goes on its own part.
    ("net.minecraft.client.model.ModelRenderer", "textureOffsetX"),
    ("net.minecraft.client.model.ModelRenderer", "textureOffsetY"),
    ("net.minecraft.client.model.ModelRenderer", "showModel"),
    ("net.minecraft.client.model.ModelRenderer", "isHidden"),
    ("net.minecraft.client.model.ModelRenderer", "mirror"),
];

/// Whether a cached table was written by this build.
async fn table_is_current(path: &Path) -> bool {
    let Some(text) = read_text(path).await else {
        return false;
    };

    text.lines().next() == Some(TABLE_HEADER)
}

/// The first line of the table the agent reads.
///
/// A table from an older build can be missing a name this build resolves, or
/// carry one it resolves differently, so the cache is keyed by this line: a file
/// that does not start with the current header is rebuilt instead of trusted.
const TABLE_HEADER: &str = "# Blockium name table v10";

/// Writes the class and member table the agent reads.
///
/// Members are listed by name only. Their descriptors cannot be translated here
/// without also translating every type they mention, while the agent can match a
/// name to a parameter shape at run time — which is stable across the versions
/// that changed those types.
async fn write_table(
    path: &Path,
    classes: &HashMap<String, String>,
    methods: &HashMap<(String, String), String>,
    fields: &HashMap<(String, String), String>,
) -> crate::Result<()> {
    let text = render_table(classes, methods, fields);
    crate::util::io::write(path, text.as_bytes()).await?;
    Ok(())
}

/// Renders the table, so its header and layout can be checked without a disk.
fn render_table(
    classes: &HashMap<String, String>,
    methods: &HashMap<(String, String), String>,
    fields: &HashMap<(String, String), String>,
) -> String {
    let mut text = String::from(TABLE_HEADER);
    text.push('\n');

    for official in NEEDED_CLASSES {
        if let Some(runtime) = classes.get(*official) {
            text.push_str("C\t");
            text.push_str(official);
            text.push('\t');
            text.push_str(runtime);
            text.push('\n');
        }
    }

    for (owner, name) in NEEDED_METHODS {
        if let Some(runtime) = methods.get(&((*owner).to_owned(), (*name).to_owned())) {
            text.push_str("M\t");
            text.push_str(owner);
            text.push('\t');
            text.push_str(name);
            text.push('\t');
            text.push_str(runtime);
            text.push('\n');
        }
    }

    for (owner, name) in NEEDED_FIELDS {
        if let Some(runtime) = fields.get(&((*owner).to_owned(), (*name).to_owned())) {
            text.push_str("F\t");
            text.push_str(owner);
            text.push('\t');
            text.push_str(name);
            text.push('\t');
            text.push_str(runtime);
            text.push('\n');
        }
    }

    text
}

/// Where the name data for the versions Mojang never mapped is published.
///
/// 1.8 to 1.12 shipped without `client_mappings`, so a vanilla client of those
/// versions has no ProGuard file to read. Forge publishes the same information
/// it needed for its own toolchain, as a class-and-member table plus the readable
/// names for the members, and that is enough to build the table the agent reads.
const MCP_MAVEN: &str = "https://maven.minecraftforge.net/de/oceanlabs/mcp";

/// The `x.y.z` part of a version id, which may carry a loader suffix.
fn game_version(version_id: &str) -> String {
    let mut parts = Vec::new();

    for part in version_id.split(['.', '-', '+']) {
        if part.chars().all(|c| c.is_ascii_digit()) && !part.is_empty() {
            parts.push(part);
            if parts.len() == 3 {
                break;
            }
        } else if !parts.is_empty() {
            break;
        }
    }

    parts.join(".")
}

/// Reads an entry out of a zip held in memory.
fn read_zip_entry(bytes: &[u8], name: &str) -> Option<String> {
    let reader = std::io::Cursor::new(bytes);
    let mut archive = zip::ZipArchive::new(reader).ok()?;
    let mut entry = archive.by_name(name).ok()?;

    let mut text = String::new();
    std::io::Read::read_to_string(&mut entry, &mut text).ok()?;
    Some(text)
}

/// The class and member names of a legacy client.
struct McpNames {
    classes: HashMap<String, String>,
    methods: HashMap<(String, String), String>,
    fields: HashMap<(String, String), String>,
    /// The readable MCP class names that exist in this client, which is what a
    /// Forge client of the same version runs them under.
    readable_classes: std::collections::HashSet<String>,
    /// The readable MCP members this client has, with their SRG identifiers.
    srg_members: std::collections::HashSet<(String, String)>,
    /// The readable names MCP gives to each member, keyed by readable name.
    readable_methods: HashMap<String, Vec<String>>,
    readable_fields: HashMap<String, Vec<String>>,
}

/// Collects the names for a version that predates Mojang's mappings.
///
/// The result is cached on disk, so the downloads happen once per version rather
/// than once per launch.
async fn mcp_names(state: &State, game_version: &str) -> crate::Result<Option<McpNames>> {
    let dir = blockium_dir(state).join("mcp").join(game_version);
    crate::util::io::create_dir_all(&dir).await?;

    let srg_path = dir.join("joined.srg");
    let methods_path = dir.join("methods.csv");
    let fields_path = dir.join("fields.csv");

    let srg = match read_text(&srg_path).await {
        Some(text) => text,
        None => {
            let Some(text) = download_srg(state, game_version, &dir).await? else {
                return Ok(None);
            };
            text
        }
    };

    let (methods_csv, fields_csv) = match (
        read_text(&methods_path).await,
        read_text(&fields_path).await,
    ) {
        (Some(methods), Some(fields)) => (methods, fields),
        _ => {
            let Some((methods, fields)) = download_mcp_csv(state, game_version, &dir).await?
            else {
                return Ok(None);
            };
            (methods, fields)
        }
    };

    Ok(Some(build_mcp_names(&srg, &methods_csv, &fields_csv)))
}

/// Downloads the class-and-member table Forge publishes.
async fn download_srg(
    state: &State,
    game_version: &str,
    dir: &Path,
) -> crate::Result<Option<String>> {
    let url = format!("{MCP_MAVEN}/mcp/{game_version}/mcp-{game_version}-srg.zip");

    let Some(bytes) = fetch_bytes(state, &url).await else {
        tracing::warn!("Blockium cosmetics: no mapping archive for {game_version}");
        return Ok(None);
    };

    let Some(text) = read_zip_entry(&bytes, "joined.srg") else {
        tracing::warn!("Blockium cosmetics: the {game_version} archive has no joined.srg");
        return Ok(None);
    };

    crate::util::io::write(&dir.join("joined.srg"), text.as_bytes()).await?;
    Ok(Some(text))
}

/// Downloads the readable names MCP gives to each member.
async fn download_mcp_csv(
    state: &State,
    game_version: &str,
    dir: &Path,
) -> crate::Result<Option<(String, String)>> {
    let Some(snapshot) = mcp_snapshot(state, game_version).await else {
        return Ok(None);
    };

    let url = format!("{MCP_MAVEN}/mcp_snapshot/{snapshot}/mcp_snapshot-{snapshot}.zip");
    let Some(bytes) = fetch_bytes(state, &url).await else {
        tracing::warn!("Blockium cosmetics: the MCP snapshot {snapshot} is unavailable");
        return Ok(None);
    };

    let (Some(methods), Some(fields)) = (
        read_zip_entry(&bytes, "methods.csv"),
        read_zip_entry(&bytes, "fields.csv"),
    ) else {
        tracing::warn!("Blockium cosmetics: the MCP snapshot {snapshot} has no name tables");
        return Ok(None);
    };

    crate::util::io::write(&dir.join("methods.csv"), methods.as_bytes()).await?;
    crate::util::io::write(&dir.join("fields.csv"), fields.as_bytes()).await?;
    Ok(Some((methods, fields)))
}

/// The newest MCP snapshot published for a game version.
///
/// MCP names snapshots after the game version they were made for, and the suffix
/// is sometimes only `x.y` for a `x.y.z` release, so both are tried.
async fn mcp_snapshot(state: &State, game_version: &str) -> Option<String> {
    let url = format!("{MCP_MAVEN}/mcp_snapshot/maven-metadata.xml");
    let bytes = fetch_bytes(state, &url).await?;
    let text = String::from_utf8_lossy(&bytes).into_owned();

    let mut candidate = game_version.to_owned();
    loop {
        let suffix = format!("-{candidate}");
        let mut best: Option<String> = None;

        for line in text.lines() {
            let line = line.trim();
            let Some(rest) = line.strip_prefix("<version>") else {
                continue;
            };
            let Some(version) = rest.strip_suffix("</version>") else {
                continue;
            };

            if version.ends_with(&suffix) && best.as_deref().map_or(true, |current| version > current)
            {
                best = Some(version.to_owned());
            }
        }

        if best.is_some() {
            return best;
        }

        // A snapshot for `1.12` covers `1.12.2`; drop the patch level and retry.
        match candidate.rsplit_once('.') {
            Some((head, tail)) if tail.chars().all(|c| c.is_ascii_digit()) && !head.is_empty() => {
                candidate = head.to_owned();
            }
            _ => return None,
        }

        if candidate.matches('.').count() == 0 {
            return None;
        }
    }
}

/// Reads a cached mapping file as text, or `None` when it is not there yet.
async fn read_text(path: &Path) -> Option<String> {
    let bytes = crate::util::io::read(path).await.ok()?;
    Some(String::from_utf8_lossy(&bytes).into_owned())
}

async fn fetch_bytes(state: &State, url: &str) -> Option<Vec<u8>> {
    match crate::util::fetch::fetch_advanced(
        reqwest::Method::GET,
        url,
        None,
        None,
        None,
        None,
        None,
        None,
        &state.fetch_semaphore,
        &state.pool,
    )
    .await
    {
        Ok(bytes) => Some(bytes.to_vec()),
        Err(error) => {
            tracing::debug!("Blockium cosmetics: {url} was not fetched: {error}");
            None
        }
    }
}

/// Turns Forge's two name tables into the one the agent reads.
///
/// `joined.srg` says which obfuscated name corresponds to which readable one, and
/// the CSV files give the members something to call them. A member only appears
/// in the result when both halves are known, so a table can never name a member
/// that does not exist.
fn build_mcp_names(srg: &str, methods_csv: &str, fields_csv: &str) -> McpNames {
    let mut official_classes = HashMap::new();
    let mut members = HashMap::new();
    let mut readable_classes = std::collections::HashSet::new();
    let mut srg_members = std::collections::HashSet::new();

    for line in srg.lines() {
        let line = line.trim_end();

        if let Some(rest) = line.strip_prefix("CL: ") {
            let parts: Vec<&str> = rest.split(' ').collect();
            if parts.len() == 2 {
                let readable = parts[1].replace('/', ".");
                official_classes.insert(readable.clone(), parts[0].to_owned());
                readable_classes.insert(readable);
            }
            continue;
        }

        let Some((tag, rest)) = line.split_once(' ') else {
            continue;
        };

        if tag != "MD:" && tag != "FD:" {
            continue;
        }

        let parts: Vec<&str> = rest.split(' ').collect();
        let (notch, official) = match (tag, parts.len()) {
            ("MD:", 4) => (parts[0], parts[2]),
            ("FD:", 2) => (parts[0], parts[1]),
            _ => continue,
        };

        let (Some((_, notch_name)), Some((owner, name))) =
            (notch.rsplit_once('/'), official.rsplit_once('/'))
        else {
            continue;
        };

        let owner = owner.replace('/', ".");
        members.insert((owner.clone(), name.to_owned()), notch_name.to_owned());
        srg_members.insert((owner, name.to_owned()));
    }

    let readable = parse_mcp_csv(methods_csv);
    let readable_fields = parse_mcp_csv(fields_csv);

    let mut methods = HashMap::new();
    let mut fields = HashMap::new();

    for (official, name) in NEEDED_METHODS {
        let Some(ids) = readable.get(*name) else {
            continue;
        };

        // One readable name can cover several overloads that the client keeps
        // apart under different SRG ids (`scale(float, float, float)` and
        // `scale(double, double, double)` share `func_179139_a` only in the CSV,
        // not in the class). Every candidate is kept and the agent picks the one
        // whose parameter types fit.
        let mut candidates: Vec<String> = Vec::new();

        for id in ids {
            if let Some(runtime) = members.get(&((*official).to_owned(), id.clone())) {
                if !candidates.contains(runtime) {
                    candidates.push(runtime.clone());
                }
            }
        }

        if !candidates.is_empty() {
            methods.insert(
                ((*official).to_owned(), (*name).to_owned()),
                candidates.join("|"),
            );
        }
    }

    for (official, name) in NEEDED_FIELDS {
        let Some(ids) = readable_fields.get(*name) else {
            continue;
        };

        for id in ids {
            if let Some(runtime) = members.get(&((*official).to_owned(), id.clone())) {
                fields.insert(((*official).to_owned(), (*name).to_owned()), runtime.clone());
                break;
            }
        }
    }

    let classes = NEEDED_CLASSES
        .iter()
        .filter_map(|official| {
            official_classes
                .get(*official)
                .map(|runtime| ((*official).to_owned(), runtime.clone()))
        })
        .collect();

    McpNames {
        classes,
        methods,
        fields,
        readable_classes,
        srg_members,
        readable_methods: readable,
        readable_fields,
    }
}

/// Rewrites the MCP table for a Forge client of the same version.
///
/// Forge deobfuscates the class names to MCP's readable ones but leaves the
/// members under their SRG identifiers, so `AbstractClientPlayer` is found by
/// its readable name and `getLocationSkin` is called as `func_110306_p`. The
/// readable member names from the CSV are what connects one to the other.
fn forge_legacy_table(names: &McpNames) -> McpNames {
    let classes = NEEDED_CLASSES
        .iter()
        .filter(|official| names.readable_classes.contains(**official))
        .map(|official| ((*official).to_owned(), (*official).to_owned()))
        .collect();

    let mut methods = HashMap::new();
    for (official, name) in NEEDED_METHODS {
        let Some(ids) = names.readable_methods.get(*name) else {
            continue;
        };

        let mut candidates: Vec<String> = Vec::new();

        for id in ids {
            if names.srg_members.contains(&((*official).to_owned(), id.clone()))
                && !candidates.contains(id)
            {
                candidates.push(id.clone());
            }
        }

        if !candidates.is_empty() {
            methods.insert(
                ((*official).to_owned(), (*name).to_owned()),
                candidates.join("|"),
            );
        }
    }

    let mut fields = HashMap::new();
    for (official, name) in NEEDED_FIELDS {
        let Some(ids) = names.readable_fields.get(*name) else {
            continue;
        };

        for id in ids {
            if names.srg_members.contains(&((*official).to_owned(), id.clone())) {
                fields.insert(((*official).to_owned(), (*name).to_owned()), id.clone());
                break;
            }
        }
    }

    McpNames {
        classes,
        methods,
        fields,
        readable_classes: std::collections::HashSet::new(),
        srg_members: std::collections::HashSet::new(),
        readable_methods: HashMap::new(),
        readable_fields: HashMap::new(),
    }
}

/// Reads one of MCP's `name,id` tables into readable name to identifier lists.
///
/// A readable name can map to several identifiers, because the same name is used
/// by unrelated members of different classes, so the caller has to try each one
/// against the class it is asking about.
fn parse_mcp_csv(text: &str) -> HashMap<String, Vec<String>> {
    let mut readable: HashMap<String, Vec<String>> = HashMap::new();

    for line in text.lines().skip(1) {
        let mut parts = line.trim().split(',');

        let Some(id) = parts.next() else {
            continue;
        };
        let Some(name) = parts.next() else {
            continue;
        };

        if id.is_empty() || name.is_empty() {
            continue;
        }

        readable
            .entry(name.to_owned())
            .or_default()
            .push(id.to_owned());
    }

    readable
}

/// Builds and caches the table for a client that predates Mojang's mappings.
async fn prepare_mcp(
    state: &State,
    version_id: &str,
    jar: PathBuf,
    namespace: RuntimeNamespace,
) -> crate::Result<Option<AgentLaunch>> {
    let dir = blockium_dir(state).join("names");
    crate::util::io::create_dir_all(&dir).await?;

    let cache = dir.join(format!("{version_id}-{}.tsv", namespace.as_str()));

    if table_is_current(&cache).await {
        return Ok(Some(AgentLaunch {
            jar,
            mappings: Some(cache),
            namespace,
        }));
    }

    let version = game_version(version_id);
    let Some(names) = mcp_names(state, &version).await? else {
        return Ok(None);
    };

    // A vanilla client runs the obfuscated names the SRG file points at, while
    // Forge of the same version runs the readable class names with the SRG
    // members.
    let names = if namespace == RuntimeNamespace::Mcp {
        forge_legacy_table(&names)
    } else {
        names
    };

    write_table(&cache, &names.classes, &names.methods, &names.fields).await?;

    tracing::info!(
        "Blockium cosmetics: wrote {} class names and {} member names for {version_id} from MCP ({})",
        names.classes.len(),
        names.methods.len(),
        namespace.as_str()
    );

    Ok(Some(AgentLaunch {
        jar,
        mappings: Some(cache),
        namespace,
    }))
}

/// Resolves the agent for a launch, downloading whatever the client's names need.
///
/// Returns `None` when the table cannot be produced, which the launcher reports
/// instead of starting a game whose cosmetics would silently never appear.
pub async fn prepare(
    state: &State,
    version_id: &str,
    mappings_url: Option<&str>,
    namespace: RuntimeNamespace,
) -> crate::Result<Option<AgentLaunch>> {
    let jar = ensure_agent(state).await?;

    // Modern NeoForge runs the readable names already, so the agent needs no
    // table: every Blockium name is the name the client uses.
    if namespace == RuntimeNamespace::Official {
        tracing::info!(
            "Blockium cosmetics: {version_id} runs official names, no table needed"
        );
        return Ok(Some(AgentLaunch {
            jar,
            mappings: None,
            namespace,
        }));
    }

    let Some(url) = mappings_url else {
        // Versions Mojang never mapped have no file to read, but Forge publishes
        // the same names for its own toolchain, which is enough for a vanilla
        // client of that version.
        if namespace == RuntimeNamespace::Obfuscated || namespace == RuntimeNamespace::Mcp {
            return prepare_mcp(state, version_id, jar, namespace).await;
        }

        // A Forge client from 1.17 on answers to Mojang's class names already, so
        // it can still be patched without a table: only the member names would be
        // missing, and the agent says so in the log rather than guessing.
        if namespace == RuntimeNamespace::Srg {
            tracing::warn!(
                "Blockium cosmetics: {version_id} has no mapping file; \
                 patching with the readable names only"
            );
            return Ok(Some(AgentLaunch {
                jar,
                mappings: None,
                namespace,
            }));
        }

        tracing::warn!(
            "Blockium cosmetics: {version_id} has no published class names"
        );
        return Ok(None);
    };

    let dir = blockium_dir(state).join("names");
    crate::util::io::create_dir_all(&dir).await?;

    let cache = dir.join(format!("{version_id}-{}.tsv", namespace.as_str()));
    if table_is_current(&cache).await {
        return Ok(Some(AgentLaunch {
            jar,
            mappings: Some(cache),
            namespace,
        }));
    }

    let raw = crate::util::fetch::fetch_advanced(
        reqwest::Method::GET,
        url,
        None,
        None,
        None,
        None,
        None,
        None,
        &state.fetch_semaphore,
        &state.pool,
    )
    .await?;

    let raw = String::from_utf8_lossy(&raw).into_owned();

    let Some(mut names) = parse_proguard(&raw) else {
        tracing::warn!(
            "Blockium cosmetics: the names for {version_id} did not look like a mapping file"
        );
        return Ok(None);
    };

    if namespace == RuntimeNamespace::Intermediary {
        let intermediary = ensure_intermediary(state, version_id).await?;
        let Some(intermediary) = intermediary else {
            tracing::warn!(
                "Blockium cosmetics: Fabric intermediary for {version_id} is unavailable"
            );
            return Ok(None);
        };
        retarget_intermediary(&intermediary, &mut names);
    }

    if namespace == RuntimeNamespace::Srg {
        let mc = game_version(version_id);

        // A Forge client that runs readable names needs no SRG name, so a missing
        // table is not fatal: the readable names are written as they are and the
        // patch still applies to every generation that looks a member up by type.
        match forge_srg(state, &mc).await? {
            Some(text) => retarget_srg(&parse_tsrg(&text, &names.reverse), &mut names),
            None => tracing::warn!(
                "Blockium cosmetics: no SRG names for {mc}; \
                 a client that answers to them keeps its own appearance"
            ),
        }
    }

    write_table(&cache, &names.classes, &names.methods, &names.fields).await?;

    tracing::info!(
        "Blockium cosmetics: wrote {} class names and {} member names for {version_id} ({})",
        names.classes.len(),
        names.methods.len(),
        namespace.as_str()
    );

    Ok(Some(AgentLaunch {
        jar,
        mappings: Some(cache),
        namespace,
    }))
}

/// The readable names of a client, as read from Mojang's mapping file.
///
/// The reverse table is kept because an SRG file names its types by their
/// obfuscated names, and identifying which member an entry describes needs the
/// readable name to compare signatures.
#[derive(Default)]
struct Mappings {
    /// Readable class name to the name the client runs it under.
    classes: HashMap<String, String>,
    /// The same mapping backwards, obfuscated to readable.
    reverse: HashMap<String, String>,
    methods: HashMap<(String, String), String>,
    fields: HashMap<(String, String), String>,
    /// Owner and name to every shape the readable name has, which is what tells
    /// two members of the same class apart when they share an obfuscated name.
    /// An overloaded readable name keeps all of its signatures, so a retarget
    /// can find the SRG name of each overload rather than only the last one.
    shapes: HashMap<(String, String), Vec<Shape>>,
}

/// Reads the class and member lines of Mojang's ProGuard mapping.
///
/// Member lines carry a `start:end:` range in front of the signature, which is
/// the one part of the format that has to be stripped before the name can be
/// read.
fn parse_proguard(text: &str) -> Option<Mappings> {
    let mut names = Mappings::default();
    let mut owner: Option<&str> = None;

    for line in text.lines() {
        if line.is_empty() || line.starts_with('#') {
            continue;
        }

        if line.starts_with(' ') || line.starts_with('\t') {
            let Some(current) = owner else {
                continue;
            };

            let Some((left, right)) = line.rsplit_once(" -> ") else {
                continue;
            };

            let runtime = right.trim();
            let mut signature = left.trim();

            // `123:456:` in front of a method, `123:` in front of a field.
            for _ in 0..2 {
                let Some((head, tail)) = signature.split_once(':') else {
                    break;
                };
                if !head.is_empty() && head.chars().all(|c| c.is_ascii_digit()) {
                    signature = tail;
                } else {
                    break;
                }
            }

            if let Some(open) = signature.find('(') {
                let Some(space) = signature[..open].rfind(' ') else {
                    continue;
                };
                let name = signature[space + 1..open].trim();
                if !name.is_empty() && !name.starts_with('<') {
                    let key = (current.to_owned(), name.to_owned());

                    let result = simple_name(&signature[..space].trim().to_owned());
                    let mut shape = source_shape(&signature[open..]);
                    shape.push_str("->");
                    shape.push_str(&result);

                    let shapes = names.shapes.entry(key.clone()).or_default();
                    if !shapes.iter().any(|existing| existing == &shape) {
                        shapes.push(shape);
                    }
                    match names.methods.get_mut(&key) {
                        Some(existing) => {
                            if !existing.split('|').any(|part| part == runtime) {
                                existing.push('|');
                                existing.push_str(runtime);
                            }
                        }
                        None => {
                            names.methods.insert(key, runtime.to_owned());
                        }
                    }
                }
            } else {
                let Some(space) = signature.rfind(' ') else {
                    continue;
                };
                let name = signature[space + 1..].trim();
                if !name.is_empty() {
                    names
                        .fields
                        .insert((current.to_owned(), name.to_owned()), runtime.to_owned());
                }
            }

            continue;
        }

        let Some((left, right)) = line.split_once(" -> ") else {
            owner = None;
            continue;
        };

        let official = left.trim();
        let runtime = right.trim().trim_end_matches(':');

        if !official.is_empty() && !runtime.is_empty() {
            names.classes.insert(official.to_owned(), runtime.to_owned());
            names.reverse.insert(runtime.to_owned(), official.to_owned());
            owner = Some(official);
        }
    }

    (names.classes.len() > 1000).then_some(names)
}

/// One method line of Fabric's intermediary table.
///
/// The descriptor is kept because an obfuscated class reuses one short name for
/// every overload, so the name alone cannot tell which intermediary name belongs
/// to which readable method. Fabric leaves an overload it did not name under its
/// obfuscated name, and such an overload has no entry of its own shape.
struct IntermediaryMethod {
    descriptor: String,
    name: String,
}

/// Fabric's intermediary table: obfuscated name to intermediary name.
///
/// A method can be listed under several intermediary names because an
/// obfuscated class reuses one short name for every overload, while Fabric gives
/// each overload its own stable name. Keeping every entry lets the retarget match
/// an overload by its shape rather than trusting the first name that shares the
/// obfuscated one.
struct Intermediary {
    classes: HashMap<String, String>,
    methods: HashMap<(String, String), Vec<IntermediaryMethod>>,
    fields: HashMap<(String, String), String>,
}

/// Downloads and reads the Fabric intermediary table for a version.
///
/// It is the only place the intermediary names come from, and Fabric publishes it
/// per game version, so it is cached next to the other tables.
async fn ensure_intermediary(
    state: &State,
    version_id: &str,
) -> crate::Result<Option<Intermediary>> {
    let dir = blockium_dir(state).join("names");
    crate::util::io::create_dir_all(&dir).await?;

    let cache = dir.join(format!("{version_id}-intermediary.txt"));

    let text = match crate::util::io::read_any_encoding_to_string(&cache).await {
        Ok((text, _)) => text,
        Err(_) => {
            let url = format!(
                "https://maven.fabricmc.net/net/fabricmc/intermediary/{version_id}/intermediary-{version_id}-v2.jar"
            );

            let raw = match crate::util::fetch::fetch_advanced(
                reqwest::Method::GET,
                &url,
                None,
                None,
                None,
                None,
                None,
                None,
                &state.fetch_semaphore,
                &state.pool,
            )
            .await
            {
                Ok(bytes) => bytes,
                Err(error) => {
                    tracing::warn!(
                        "Blockium cosmetics: could not download the intermediary table: {error}"
                    );
                    return Ok(None);
                }
            };

            let Some(text) = read_tiny_from_zip(&raw) else {
                return Ok(None);
            };

            crate::util::io::write(&cache, text.as_bytes()).await?;
            text
        }
    };

    Ok(Some(parse_tiny(&text)))
}

/// Pulls `mappings/mappings.tiny` out of the intermediary jar.
fn read_tiny_from_zip(bytes: &[u8]) -> Option<String> {
    let reader = std::io::Cursor::new(bytes);
    let mut archive = zip::ZipArchive::new(reader).ok()?;
    let mut entry = archive.by_name("mappings/mappings.tiny").ok()?;

    let mut text = String::new();
    std::io::Read::read_to_string(&mut entry, &mut text).ok()?;
    Some(text)
}

/// Reads the class lines of the double-namespace `tiny v2` table Fabric publishes.
fn parse_tiny(text: &str) -> Intermediary {
    let mut classes = HashMap::new();
    let mut methods: HashMap<(String, String), Vec<IntermediaryMethod>> = HashMap::new();
    let mut fields = HashMap::new();

    let mut owner_obf: Option<&str> = None;

    for line in text.lines() {
        if line.starts_with("c\t") {
            let mut parts = line.split('\t');
            let _kind = parts.next();
            let obf = parts.next();
            let intermediary = parts.next();

            if let (Some(obf), Some(intermediary)) = (obf, intermediary) {
                classes.insert(obf.to_owned(), intermediary.to_owned());
                owner_obf = Some(obf);
            }
            continue;
        }

        let Some(obf_owner) = owner_obf else {
            continue;
        };

        let trimmed = line.trim_start_matches('\t');
        if !trimmed.starts_with("m\t") && !trimmed.starts_with("f\t") {
            continue;
        }

        let mut parts = trimmed.split('\t');
        let kind = parts.next().unwrap_or_default();
        let descriptor = parts.next();
        let name = parts.next();
        let mapped = parts.next();

        if let (Some(descriptor), Some(name), Some(mapped)) = (descriptor, name, mapped) {
            if kind == "m" {
                let candidates = methods
                    .entry((obf_owner.to_owned(), name.to_owned()))
                    .or_insert_with(Vec::new);
                if !candidates
                    .iter()
                    .any(|candidate| candidate.name == mapped && candidate.descriptor == descriptor)
                {
                    candidates.push(IntermediaryMethod {
                        descriptor: descriptor.to_owned(),
                        name: mapped.to_owned(),
                    });
                }
            } else {
                fields.insert((obf_owner.to_owned(), name.to_owned()), mapped.to_owned());
            }
        }
    }

    Intermediary {
        classes,
        methods,
        fields,
    }
}

/// Rewrites a readable-to-obfuscated table into readable-to-intermediary.
///
/// The join matches the member shape as well as the name. One obfuscated name
/// is shared by every overload of a class, so a name-only join hands a readable
/// method whichever intermediary name sits under that shared name, which is a
/// sibling overload whenever the table lists one. Matching the descriptor keeps
/// each overload on its own intermediary name. An overload Fabric did not name
/// has no entry of its shape and keeps its obfuscated name, because that is the
/// name the client runs it under.
fn retarget_intermediary(intermediary: &Intermediary, names: &mut Mappings) {
    let mut resolved = HashMap::with_capacity(names.classes.len());
    for (official, obf) in names.classes.iter() {
        if let Some(mapped) = intermediary.classes.get(obf) {
            resolved.insert(official.clone(), mapped.clone());
        }
    }

    let mut resolved_methods = HashMap::with_capacity(names.methods.len());
    for ((official_owner, name), obf_name) in names.methods.iter() {
        let Some(obf_owner) = names.classes.get(official_owner) else {
            continue;
        };
        let shapes = names
            .shapes
            .get(&(official_owner.clone(), name.clone()));

        let mut alternatives: Vec<String> = Vec::new();
        for obf in obf_name.split('|') {
            let mut named = false;
            if let Some(candidates) = intermediary
                .methods
                .get(&(obf_owner.clone(), obf.to_owned()))
            {
                for candidate in candidates {
                    let shape = descriptor_shape(&candidate.descriptor, &names.reverse);
                    let wanted = match shapes {
                        Some(shapes) => shapes.iter().any(|wanted| wanted == &shape),
                        None => true,
                    };
                    if wanted {
                        named = true;
                        if !alternatives.iter().any(|existing| existing == &candidate.name) {
                            alternatives.push(candidate.name.clone());
                        }
                    }
                }
            }

            if !named && !alternatives.iter().any(|existing| existing == obf) {
                alternatives.push(obf.to_owned());
            }
        }

        if !alternatives.is_empty() {
            resolved_methods.insert(
                (official_owner.clone(), name.clone()),
                alternatives.join("|"),
            );
        }
    }

    let mut resolved_fields = HashMap::with_capacity(names.fields.len());
    for ((official_owner, name), obf_name) in names.fields.iter() {
        let Some(obf_owner) = names.classes.get(official_owner) else {
            continue;
        };

        if let Some(mapped) = intermediary
            .fields
            .get(&(obf_owner.clone(), obf_name.clone()))
        {
            resolved_fields.insert(
                (official_owner.clone(), name.clone()),
                mapped.clone(),
            );
        }
    }

    names.classes = resolved;
    names.methods = resolved_methods;
    names.fields = resolved_fields;
}

/// Where Forge publishes the SRG names its 1.17–1.20 clients answer to.
///
/// The archive is the same one Forge itself downloads to compile and patch the
/// game, so it is present on disk for a client that has already run once. It is
/// fetched here instead of read from there because a first launch has nothing on
/// disk yet, and the agent cannot wait for the game to finish installing itself.
const FORGE_MAVEN: &str = "https://maven.minecraftforge.net/de/oceanlabs/mcp/mcp_config";

/// The SRG names of a Forge client that keeps Mojang's class names.
#[derive(Default)]
struct Srg {
    /// Keyed by the obfuscated class and member. One obfuscated name is reused by
    /// unrelated members of the same class, so each candidate keeps the shape of
    /// its signature and the caller takes the one that matches.
    methods: HashMap<(String, String), Vec<(Shape, String)>>,
    fields: HashMap<(String, String), String>,
}

/// What a signature takes and returns, as text both mapping formats can produce.
///
/// A ProGuard file spells types as Java names (`boolean`, `ResourceLocation`), an
/// SRG table spells them as JVM descriptors (`Z`, `Lacq;`), and neither can be
/// compared to the other as it stands. Both are reduced to the same simple-name
/// form here, which is enough to tell `register(String, DynamicTexture)` from
/// `register(ResourceLocation, AbstractTexture)`: they share a name, an argument
/// count and an obfuscated name, and differ only in these types.
type Shape = String;

/// The newest `mcp_config` published for a game version.
///
/// Forge publishes one archive per game version per build date, so the newest
/// entry whose name starts with the version is the one that matches the client.
async fn mcp_config_version(state: &State, game_version: &str) -> Option<String> {
    let url = format!("{FORGE_MAVEN}/maven-metadata.xml");
    let bytes = fetch_bytes(state, &url).await?;
    let text = String::from_utf8_lossy(&bytes).into_owned();

    let prefix = format!("{game_version}-");
    let mut dated: Option<String> = None;
    let mut any: Option<String> = None;

    for line in text.lines() {
        let line = line.trim();
        let Some(rest) = line.strip_prefix("<version>") else {
            continue;
        };
        let Some(version) = rest.strip_suffix("</version>") else {
            continue;
        };
        let Some(suffix) = version.strip_prefix(&prefix) else {
            continue;
        };

        if any.as_deref().map_or(true, |current| version > current) {
            any = Some(version.to_owned());
        }

        // A candidate tag such as `1.20.1-rc1` sorts above the release it
        // precedes, so only the timestamped builds are compared for the newest.
        let timestamped = suffix
            .split_once('.')
            .is_some_and(|(day, clock)| {
                day.len() == 8
                    && clock.len() == 6
                    && day.chars().chain(clock.chars()).all(|c| c.is_ascii_digit())
            });

        if timestamped && dated.as_deref().map_or(true, |current| version > current) {
            dated = Some(version.to_owned());
        }
    }

    dated.or(any)
}

/// Downloads the SRG member names for a Forge client, once per game version.
async fn forge_srg(state: &State, game_version: &str) -> crate::Result<Option<String>> {
    let dir = blockium_dir(state).join("mcp").join(game_version);
    crate::util::io::create_dir_all(&dir).await?;

    let path = dir.join("joined.tsrg");
    if let Some(text) = read_text(&path).await {
        return Ok(Some(text));
    }

    let Some(version) = mcp_config_version(state, game_version).await else {
        tracing::warn!("Blockium cosmetics: Forge publishes no table for {game_version}");
        return Ok(None);
    };

    let url = format!("{FORGE_MAVEN}/{version}/mcp_config-{version}.zip");
    let Some(bytes) = fetch_bytes(state, &url).await else {
        tracing::warn!("Blockium cosmetics: the Forge table {version} is unavailable");
        return Ok(None);
    };

    // The archive holds the class-and-member table next to the patches Forge
    // applies to the game, so it has to be addressed by its full path.
    let Some(text) = read_zip_entry(&bytes, "config/joined.tsrg") else {
        tracing::warn!("Blockium cosmetics: the Forge table {version} has no joined.tsrg");
        return Ok(None);
    };

    crate::util::io::write(&path, text.as_bytes()).await?;
    Ok(Some(text))
}

/// Reads the SRG names out of `joined.tsrg`.
///
/// The file is a tree: a class sits at the left margin, its members are indented
/// once, and their parameters are indented twice. A method line carries its
/// descriptor, which is what tells two members that share an obfuscated name
/// apart: `a ()Z` and `a (Lacq;Ljava/lang/String;)V` are different members of the
/// same class.
fn parse_tsrg(text: &str, reverse: &HashMap<String, String>) -> Srg {
    let mut srg = Srg::default();
    let mut owner: Option<String> = None;

    for line in text.lines() {
        if line.is_empty() || line.starts_with('#') {
            continue;
        }

        if !line.starts_with('\t') && !line.starts_with(' ') {
            let mut parts = line.split_whitespace();
            let Some(name) = parts.next() else {
                continue;
            };
            owner = Some(name.to_owned());
            continue;
        }

        if line.starts_with("\t\t") || line.starts_with("  ") {
            continue;
        }

        let Some(current) = owner.as_ref() else {
            continue;
        };

        let parts: Vec<&str> = line.split_whitespace().collect();

        let key = parts.first().map(|name| (current.clone(), (*name).to_owned()));

        let Some(key) = key else {
            continue;
        };

        let method = match parts.len() {
            // `name readable`, or `name readable id` in the newer table.
            2 => None,
            // A descriptor is only present on a method.
            3 if parts[1].starts_with('(') => Some((parts[1], parts[2])),
            3 => None,
            // `name descriptor readable id`.
            4 => Some((parts[1], parts[2])),
            _ => continue,
        };

        let readable = match parts.len() {
            2 => parts[1],
            3 if parts[1].starts_with('(') => parts[2],
            3 => parts[1],
            4 => parts[2],
            _ => continue,
        };

        match method {
            Some((descriptor, _)) => {
                srg.methods
                    .entry(key)
                    .or_default()
                    .push((descriptor_shape(descriptor, reverse), readable.to_owned()));
            }
            None => {
                srg.fields.insert(key, readable.to_owned());
            }
        }
    }

    srg
}

/// The shape of a JVM descriptor, as `java.lang.Object`-style simple names.
///
/// `(Lacq;Ljava/lang/String;)Lacq;` becomes `ResourceLocation,String->ResourceLocation`
/// once the reverse table says `acq` is `ResourceLocation`. A type the table does
/// not name keeps its obfuscated name, which still distinguishes it from every
/// other type in the same signature.
fn descriptor_shape(descriptor: &str, reverse: &HashMap<String, String>) -> Shape {
    let Some(open) = descriptor.find('(') else {
        return String::new();
    };
    let Some(close) = descriptor[open..].find(')').map(|index| index + open) else {
        return String::new();
    };

    let mut parameters = Vec::new();
    let mut single = String::from("(");
    single.push_str(&descriptor[open + 1..close]);
    single.push(')');
    split_descriptor_types(&single, reverse, &mut parameters);

    let mut shape = parameters.join(",");
    shape.push_str("->");
    shape.push_str(&descriptor_type(&descriptor[close + 1..], reverse));
    shape
}

/// Splits a descriptor's argument list into simple type names.
fn split_descriptor_types(descriptor: &str, reverse: &HashMap<String, String>, out: &mut Vec<String>) {
    let Some(open) = descriptor.find('(') else {
        return;
    };
    let Some(close) = descriptor[open..].find(')').map(|index| index + open) else {
        return;
    };

    let mut rest = &descriptor[open + 1..close];

    while !rest.is_empty() {
        let length = descriptor_type_length(rest);
        if length == 0 {
            break;
        }
        out.push(descriptor_type(&rest[..length], reverse));
        rest = &rest[length..];
    }
}

/// How many characters of a descriptor one type occupies.
fn descriptor_type_length(descriptor: &str) -> usize {
    let bytes = descriptor.as_bytes();
    let mut index = 0;

    while index < bytes.len() && bytes[index] == b'[' {
        index += 1;
    }

    if index >= bytes.len() {
        return 0;
    }

    if bytes[index] == b'L' {
        match descriptor[index..].find(';') {
            Some(end) => index + end + 1,
            None => 0,
        }
    } else {
        index + 1
    }
}

/// The simple name of one descriptor type.
fn descriptor_type(descriptor: &str, reverse: &HashMap<String, String>) -> String {
    let dimensions = descriptor.len() - descriptor.trim_start_matches('[').len();
    let base = &descriptor[dimensions..];

    let mut name = match base {
        "Z" => "boolean".to_owned(),
        "B" => "byte".to_owned(),
        "C" => "char".to_owned(),
        "S" => "short".to_owned(),
        "I" => "int".to_owned(),
        "J" => "long".to_owned(),
        "F" => "float".to_owned(),
        "D" => "double".to_owned(),
        "V" => "void".to_owned(),
        _ => {
            let internal = base.trim_start_matches('L').trim_end_matches(';');
            match reverse.get(internal) {
                Some(official) => simple_name(official),
                None => simple_name(internal),
            }
        }
    };

    for _ in 0..dimensions {
        name.push_str("[]");
    }

    name
}

/// A type name without its package, so both mapping formats agree on it.
///
/// An inner class is written `Outer.Inner` in a ProGuard file and `Outer$Inner`
/// in a descriptor, so both separators are treated the same and only the last
/// segment is kept.
fn simple_name(name: &str) -> String {
    let name = name.replace('/', ".");
    let name = name.replace('$', ".");
    let name = match name.split_once('<') {
        Some((head, _)) => head.to_owned(),
        None => name,
    };

    match name.rsplit_once('.') {
        Some((_, tail)) => tail.to_owned(),
        None => name,
    }
}

/// The shape of a source-level signature, as simple type names.
///
/// `(boolean,net.minecraft.resources.ResourceLocation)` becomes
/// `boolean,ResourceLocation`, which is the form a JVM descriptor is reduced to
/// as well. A generic argument can hold a comma of its own, so the split happens
/// at bracket depth zero.
fn source_shape(signature: &str) -> Shape {
    let Some(open) = signature.find('(') else {
        return String::new();
    };
    let Some(close) = signature[open..].find(')').map(|index| index + open) else {
        return String::new();
    };

    let arguments = &signature[open + 1..close];

    if arguments.trim().is_empty() {
        return String::new();
    }

    let mut types = Vec::new();
    let mut current = String::new();
    let mut depth = 0;

    for character in arguments.chars() {
        match character {
            '<' => {
                depth += 1;
                current.push(character);
            }
            '>' => {
                depth -= 1;
                current.push(character);
            }
            ',' if depth == 0 => {
                types.push(simple_name(&current));
                current.clear();
            }
            _ => current.push(character),
        }
    }

    types.push(simple_name(&current));
    types.join(",")
}

/// Rewrites a readable-to-obfuscated table into one a Forge client answers to.
///
/// The class names stay readable, because Forge kept Mojang's naming there. The
/// members become a pair: the readable name first, the SRG name after it, so the
/// same table patches a Forge build that renamed its members and a NeoForge one
/// that did not.
fn retarget_srg(srg: &Srg, names: &mut Mappings) {
    let mut identity = HashMap::with_capacity(names.classes.len());
    for official in names.classes.keys() {
        identity.insert(official.clone(), official.clone());
    }

    let mut resolved_methods = HashMap::with_capacity(names.methods.len());
    for ((official_owner, name), obf_name) in names.methods.iter() {
        let Some(obf_owner) = names.classes.get(official_owner) else {
            continue;
        };

        // A readable name shared by overloads has one signature per overload, and
        // an SRG client gives each overload its own name. Listing every match lets
        // the agent pick the overload by its parameter types; trusting only the
        // first shape would pair `register(ResourceLocation, AbstractTexture)`
        // with the SRG name of `register(String, DynamicTexture)`.
        let shapes = names
            .shapes
            .get(&(official_owner.clone(), name.clone()))
            .cloned()
            .unwrap_or_default();

        let mut matched: Vec<String> = Vec::new();
        for candidate_name in obf_name.split('|') {
            let Some(candidates) = srg
                .methods
                .get(&(obf_owner.clone(), candidate_name.to_owned()))
            else {
                continue;
            };

            for (shape, readable) in candidates {
                if shapes.iter().any(|wanted| wanted == shape)
                    && !matched.iter().any(|existing| existing == readable)
                {
                    matched.push(readable.clone());
                }
            }
        }

        let runtime = if matched.is_empty() {
            name.clone()
        } else {
            let mut parts = vec![name.clone()];
            parts.extend(matched);
            parts.join("|")
        };

        resolved_methods.insert((official_owner.clone(), name.clone()), runtime);
    }

    let mut resolved_fields = HashMap::with_capacity(names.fields.len());
    for ((official_owner, name), obf_name) in names.fields.iter() {
        let Some(obf_owner) = names.classes.get(official_owner) else {
            continue;
        };

        let runtime = match srg.fields.get(&(obf_owner.clone(), obf_name.clone())) {
            Some(srg_name) => format!("{name}|{srg_name}"),
            None => name.clone(),
        };

        resolved_fields.insert((official_owner.clone(), name.clone()), runtime);
    }

    names.classes = identity;
    names.methods = resolved_methods;
    names.fields = resolved_fields;
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Class lines sit at column zero and member lines are indented, so a parser
    /// that ignores indentation ends up with members as class names. Member lines
    /// also carry a `start:end:` range that has to be stripped.
    #[test]
    fn reads_classes_and_members_from_a_proguard_file() {
        let mut text = String::from("# (c) Mojang\n");
        text.push_str("net.minecraft.client.player.AbstractClientPlayer -> gwf:\n");
        text.push_str("# {\"fileName\":\"AbstractClientPlayer.java\"}\n");
        text.push_str("    91:105:net.minecraft.client.resources.PlayerSkin getSkin() -> a\n");
        text.push_str("    120:130:int someField -> b\n");
        text.push_str("net.minecraft.client.Minecraft -> fue:\n");

        for index in 0..2000 {
            text.push_str(&format!("net.minecraft.filler.Class{index} -> f{index}:\n"));
        }

        let names = parse_proguard(&text).expect("a mapping file");

        assert_eq!(
            names.classes.get("net.minecraft.client.player.AbstractClientPlayer"),
            Some(&"gwf".to_owned())
        );
        assert_eq!(names.classes.get("net.minecraft.client.Minecraft"), Some(&"fue".to_owned()));
        assert_eq!(
            names.reverse.get("gwf"),
            Some(&"net.minecraft.client.player.AbstractClientPlayer".to_owned())
        );
        assert_eq!(
            names.methods.get(&(
                "net.minecraft.client.player.AbstractClientPlayer".to_owned(),
                "getSkin".to_owned()
            )),
            Some(&"a".to_owned())
        );
        assert_eq!(
            names.shapes.get(&(
                "net.minecraft.client.player.AbstractClientPlayer".to_owned(),
                "getSkin".to_owned()
            )),
            Some(&vec!["->PlayerSkin".to_owned()])
        );
        assert_eq!(
            names.fields.get(&(
                "net.minecraft.client.player.AbstractClientPlayer".to_owned(),
                "someField".to_owned()
            )),
            Some(&"b".to_owned())
        );
    }

    /// Both mapping formats spell a signature differently, and the SRG join is
    /// only correct if they are reduced to the same shape. `register` is the case
    /// that proves it: two members share the name `a` and the argument count.
    #[test]
    fn matches_signatures_across_the_two_mapping_formats() {
        let signature = "(net.minecraft.resources.ResourceLocation,boolean[],java.util.Map<java.lang.String,int>)void";
        assert_eq!(
            source_shape(signature),
            "ResourceLocation,boolean[],Map"
        );

        let mut reverse = HashMap::new();
        reverse.insert(
            "acq".to_owned(),
            "net.minecraft.resources.ResourceLocation".to_owned(),
        );
        reverse.insert("acq$a".to_owned(), "net.minecraft.resources.ResourceLocation$Flag".to_owned());

        assert_eq!(
            descriptor_shape("(Lacq;[ZLacq$a;)V", &reverse),
            "ResourceLocation,boolean[],Flag->void"
        );
        assert_eq!(descriptor_shape("(Lacq;[ZLacq$a;)Lacq;", &reverse).split("->").next(), Some("ResourceLocation,boolean[],Flag"));
    }

    /// Fabric publishes its table with obfuscated class names and intermediary
    /// names, and the retarget has to keep only the pairs it can resolve.
    #[test]
    fn retargets_through_the_intermediary_table() {
        // One obfuscated name `a` is shared by every overload, and the
        // intermediary table gives each of them a different stable name.
        let tiny = "tiny\t2\t0\tofficial\tintermediary\n\
                    c\tgwf\tnet/minecraft/class_742\n\
                    \tm\t(Lgwf;FF)V\ta\tmethod_3228\n\
                    \tm\t(Ljava/util/List;Ljava/lang/Void;)V\ta\tmethod_9999\n\
                    \tf\tLa;\tb\tfield_3916\n";
        let intermediary = parse_tiny(tiny);

        assert_eq!(
            intermediary.classes.get("gwf"),
            Some(&"net/minecraft/class_742".to_owned())
        );
        assert_eq!(
            intermediary
                .methods
                .get(&("gwf".to_owned(), "a".to_owned()))
                .map(|entries| entries.iter().map(|entry| entry.name.as_str()).collect::<Vec<_>>()),
            Some(vec!["method_3228", "method_9999"])
        );

        let mut names = Mappings::default();
        names.classes.insert(
            "net.minecraft.client.player.AbstractClientPlayer".to_owned(),
            "gwf".to_owned(),
        );
        names.classes.insert("unknown.Class".to_owned(), "zzz".to_owned());

        names.methods.insert(
            (
                "net.minecraft.client.player.AbstractClientPlayer".to_owned(),
                "getSkin".to_owned(),
            ),
            "a".to_owned(),
        );

        retarget_intermediary(&intermediary, &mut names);

        assert_eq!(
            names.classes.get("net.minecraft.client.player.AbstractClientPlayer"),
            Some(&"net/minecraft/class_742".to_owned())
        );
        assert_eq!(names.classes.get("unknown.Class"), None);
        assert_eq!(
            names.methods.get(&(
                "net.minecraft.client.player.AbstractClientPlayer".to_owned(),
                "getSkin".to_owned()
            )),
            Some(&"method_3228|method_9999".to_owned())
        );
    }

    /// Fabric does not name every overload, and the overloads of a class share
    /// one obfuscated name. A readable method whose shape has an intermediary
    /// entry gets that name; one whose shape has none keeps the obfuscated name
    /// the client actually runs it under, instead of a sibling's intermediary
    /// name.
    #[test]
    fn joins_intermediary_names_by_shape() {
        let tiny = "tiny\t2\t0\tofficial\tintermediary\n\
                    c\thxs\tnet/minecraft/class_922\n\
                    \tm\t(Lieh;)F\tc\tmethod_23185\n\
                    c\tijt\tnet/minecraft/class_12249\n\
                    \tm\t(Lamo;)Lijs;\tf\tmethod_75990\n";
        let intermediary = parse_tiny(tiny);

        let renderer = "net.minecraft.client.renderer.entity.LivingEntityRenderer".to_owned();
        let types = "net.minecraft.client.renderer.rendertype.RenderTypes".to_owned();

        let mut names = Mappings::default();
        names.classes.insert(renderer.clone(), "hxs".to_owned());
        names.classes.insert(types.clone(), "ijt".to_owned());
        names.reverse.insert(
            "gzm".to_owned(),
            "net.minecraft.client.model.EntityModel".to_owned(),
        );
        names.reverse.insert(
            "ieh".to_owned(),
            "net.minecraft.client.renderer.entity.state.LivingEntityRenderState".to_owned(),
        );
        names.reverse.insert("amo".to_owned(), "net.minecraft.resources.Identifier".to_owned());
        names.reverse.insert(
            "ijs".to_owned(),
            "net.minecraft.client.renderer.rendertype.RenderType".to_owned(),
        );

        // `getModel` shares `c` with the tint method, but only the tint method
        // has an intermediary entry.
        names
            .methods
            .insert((renderer.clone(), "getModel".to_owned()), "c".to_owned());
        names.shapes.insert(
            (renderer.clone(), "getModel".to_owned()),
            vec!["->EntityModel".to_owned()],
        );
        names.methods.insert(
            (renderer.clone(), "getModelTint".to_owned()),
            "c".to_owned(),
        );
        names.shapes.insert(
            (renderer.clone(), "getModelTint".to_owned()),
            vec!["LivingEntityRenderState->float".to_owned()],
        );
        // This method is not in the intermediary table at all.
        names
            .methods
            .insert((renderer.clone(), "isBaby".to_owned()), "d".to_owned());
        names.shapes.insert(
            (renderer.clone(), "isBaby".to_owned()),
            vec!["->boolean".to_owned()],
        );
        names
            .methods
            .insert((types.clone(), "entityCutout".to_owned()), "f".to_owned());
        names.shapes.insert(
            (types.clone(), "entityCutout".to_owned()),
            vec!["Identifier->RenderType".to_owned()],
        );

        retarget_intermediary(&intermediary, &mut names);

        assert_eq!(
            names.methods.get(&(renderer.clone(), "getModel".to_owned())),
            Some(&"c".to_owned())
        );
        assert_eq!(
            names.methods.get(&(renderer.clone(), "getModelTint".to_owned())),
            Some(&"method_23185".to_owned())
        );
        assert_eq!(
            names.methods.get(&(renderer.clone(), "isBaby".to_owned())),
            Some(&"d".to_owned())
        );
        assert_eq!(
            names.methods.get(&(types, "entityCutout".to_owned())),
            Some(&"method_75990".to_owned())
        );
    }

    /// A Forge client of this era answers to `m_108560_()`, not
    /// `getSkinTextureLocation()`. Both names go into the table so the patch
    /// applies whether the installed build renamed its members or not.
    ///
    /// The class reuses `a` for a flag and for a static helper, which is exactly
    /// the case a name-only lookup gets wrong: it would hand the agent
    /// `m_172521_`, whose arguments do not match the flag patch.
    #[test]
    fn retargets_through_the_forge_srg_table() {
        let tsrg = "tsrg2 obf srg id\n\
                    fiv net/minecraft/src/C_4102_ 4102\n\
                    \ta ()Z m_108555_ 108555\n\
                    \ta (Lacq;Ljava/lang/String;)V m_172521_ 172521\n\
                    \td ()Lacq; m_108560_ 108560\n\
                    \tj ()Ljava/lang/String; m_108564_ 108564\n\
                    \t\tstatic\n\
                    \t\t0 o p_108557_ 108557\n\
                    \tk f_1234_ 1234\n\
                    vkc net/minecraft/src/C_4490_ 4490\n\
                    \ta (Ljava/lang/String;Lfui;)Lacq; m_118495_ 118495\n\
                    \ta (Lacq;Lfug;)V m_118496_ 118496\n";

        let mut reverse = HashMap::new();
        reverse.insert("acq".to_owned(), "net.minecraft.resources.ResourceLocation".to_owned());
        reverse.insert("fui".to_owned(), "net.minecraft.client.renderer.texture.DynamicTexture".to_owned());
        reverse.insert("fug".to_owned(), "net.minecraft.client.renderer.texture.AbstractTexture".to_owned());

        let srg = parse_tsrg(tsrg, &reverse);

        assert_eq!(
            srg.methods
                .get(&("fiv".to_owned(), "a".to_owned()))
                .map(|candidates| candidates.len()),
            Some(2)
        );
        assert_eq!(
            srg.fields.get(&("fiv".to_owned(), "k".to_owned())),
            Some(&"f_1234_".to_owned())
        );
        // The parameter line names a local of the method above, not the class.
        assert_eq!(
            srg.methods.get(&("fiv".to_owned(), "o".to_owned())),
            None
        );

        let owner = "net.minecraft.client.player.AbstractClientPlayer".to_owned();
        let textures = "net.minecraft.client.renderer.texture.TextureManager".to_owned();

        let mut names = Mappings::default();
        names.classes.insert(owner.clone(), "fiv".to_owned());
        names.classes.insert(textures.clone(), "vkc".to_owned());

        names.methods.insert(
            (owner.clone(), "getSkinTextureLocation".to_owned()),
            "d".to_owned(),
        );
        names.methods.insert((owner.clone(), "isCapeLoaded".to_owned()), "a".to_owned());
        names.methods.insert((owner.clone(), "getUnknown".to_owned()), "zz".to_owned());
        // Two members of the same class share a name, an obfuscated name and an
        // argument count, and differ only in their types.
        names.methods.insert(
            (textures.clone(), "register".to_owned()),
            "a".to_owned(),
        );

        names.shapes.insert(
            (owner.clone(), "getSkinTextureLocation".to_owned()),
            vec!["->ResourceLocation".to_owned()],
        );
        names.shapes.insert(
            (owner.clone(), "isCapeLoaded".to_owned()),
            vec!["->boolean".to_owned()],
        );
        names.shapes.insert(
            (textures.clone(), "register".to_owned()),
            vec!["String,DynamicTexture->ResourceLocation".to_owned()],
        );

        retarget_srg(&srg, &mut names);

        // The class keeps its readable name, because that is what Forge runs.
        assert_eq!(names.classes.get(&owner), Some(&owner));
        assert_eq!(
            names.methods.get(&(owner.clone(), "getSkinTextureLocation".to_owned())),
            Some(&"getSkinTextureLocation|m_108560_".to_owned())
        );
        // The boolean `a` wins over the two-argument one.
        assert_eq!(
            names.methods.get(&(owner.clone(), "isCapeLoaded".to_owned())),
            Some(&"isCapeLoaded|m_108555_".to_owned())
        );
        // The string-and-texture `register` wins over the one that returns void.
        assert_eq!(
            names.methods.get(&(textures.clone(), "register".to_owned())),
            Some(&"register|m_118495_".to_owned())
        );
        // A member the table does not mention keeps the readable name alone
        // rather than being dropped.
        assert_eq!(
            names.methods.get(&(owner.clone(), "getUnknown".to_owned())),
            Some(&"getUnknown".to_owned())
        );
    }

    /// A readable name shared by overloads maps to the SRG name of every
    /// overload, because the table cannot know which one the agent will call:
    /// `TextureManager.register` is both the legacy string form and the modern
    /// identifier form, and the agent always asks for the modern one.
    #[test]
    fn lists_every_srg_overload_of_an_overloaded_member() {
        let tsrg = "tsrg2 obf srg id\n\
                    vkc net/minecraft/src/C_4490_ 4490\n\
                    \ta (Ljava/lang/String;Lfui;)Lacq; m_118490_ 118490\n\
                    \ta (Lacq;Lfug;)V m_118495_ 118495\n\
                    ehk net/minecraft/src/C_3148_ 3148\n\
                    \ta (Lehk$a;Ljava/nio/ByteBuffer;)Lehk; m_85051_ 85051\n\
                    \ta (Ljava/io/InputStream;)Lehk; m_85058_ 85058\n";

        let mut reverse = HashMap::new();
        reverse.insert(
            "acq".to_owned(),
            "net.minecraft.resources.ResourceLocation".to_owned(),
        );
        reverse.insert(
            "fui".to_owned(),
            "net.minecraft.client.renderer.texture.DynamicTexture".to_owned(),
        );
        reverse.insert(
            "fug".to_owned(),
            "net.minecraft.client.renderer.texture.AbstractTexture".to_owned(),
        );
        reverse.insert(
            "ehk".to_owned(),
            "com.mojang.blaze3d.platform.NativeImage".to_owned(),
        );
        reverse.insert(
            "ehk$a".to_owned(),
            "com.mojang.blaze3d.platform.NativeImage$Format".to_owned(),
        );

        let srg = parse_tsrg(tsrg, &reverse);

        let textures = "net.minecraft.client.renderer.texture.TextureManager".to_owned();
        let image = "com.mojang.blaze3d.platform.NativeImage".to_owned();

        let mut names = Mappings::default();
        names.classes.insert(textures.clone(), "vkc".to_owned());
        names.classes.insert(image.clone(), "ehk".to_owned());
        names
            .methods
            .insert((textures.clone(), "register".to_owned()), "a".to_owned());
        names.methods.insert((image.clone(), "read".to_owned()), "a".to_owned());

        names.shapes.insert(
            (textures.clone(), "register".to_owned()),
            vec![
                "String,DynamicTexture->ResourceLocation".to_owned(),
                "ResourceLocation,AbstractTexture->void".to_owned(),
            ],
        );
        names.shapes.insert(
            (image.clone(), "read".to_owned()),
            vec![
                "Format,ByteBuffer->NativeImage".to_owned(),
                "InputStream->NativeImage".to_owned(),
            ],
        );

        retarget_srg(&srg, &mut names);

        assert_eq!(
            names.methods.get(&(textures, "register".to_owned())),
            Some(&"register|m_118490_|m_118495_".to_owned())
        );
        assert_eq!(
            names.methods.get(&(image, "read".to_owned())),
            Some(&"read|m_85051_|m_85058_".to_owned())
        );
    }

    /// A cached table is only reused when this build wrote it: a table from an
    /// older build can lack a name this build resolves, and trusting it would
    /// leave the game patched with stale names until the user clears their
    /// metadata by hand.
    #[test]
    fn a_table_carries_the_header_the_cache_is_checked_against() {
        let mut classes = HashMap::new();
        classes.insert(
            "net.minecraft.client.player.AbstractClientPlayer".to_owned(),
            "fiv".to_owned(),
        );

        let mut methods = HashMap::new();
        methods.insert(
            (
                "net.minecraft.client.player.AbstractClientPlayer".to_owned(),
                "getSkinTextureLocation".to_owned(),
            ),
            "getSkinTextureLocation|m_108560_".to_owned(),
        );

        let text = render_table(&classes, &methods, &HashMap::new());

        assert_eq!(text.lines().next(), Some(TABLE_HEADER));
        assert!(text.contains("\tgetSkinTextureLocation|m_108560_\n"));
        // A class the build did not resolve is left out rather than written with
        // its readable name, which the agent would take for a real name.
        assert!(!text.contains("net.minecraft.client.Minecraft"));
    }

    #[test]
    fn reads_only_the_game_part_of_a_version_id() {
        assert_eq!(game_version("1.8.9"), "1.8.9");
        assert_eq!(game_version("1.12.2-14.23.5.2859"), "1.12.2");
        assert_eq!(game_version("1.20.1-forge-47.4.10"), "1.20.1");
        assert_eq!(game_version("26.2"), "26.2");
    }

    /// The same readable name is used by unrelated members, so a CSV lookup has to
    /// keep every identifier rather than the last one seen.
    #[test]
    fn keeps_every_identifier_for_a_readable_name() {
        let csv = "searge,name,side,desc\n\
                   func_1,getLocationSkin,0,\n\
                   func_2,getLocationSkin,0,\n\
                   func_3,getLocationCape,0,\n";
        let readable = parse_mcp_csv(csv);

        assert_eq!(
            readable.get("getLocationSkin"),
            Some(&vec!["func_1".to_owned(), "func_2".to_owned()])
        );
        assert_eq!(
            readable.get("getLocationCape"),
            Some(&vec!["func_3".to_owned()])
        );
    }

    /// A legacy client's names come from Forge's class table and its CSV, and a
    /// member only survives when both halves agree on the class it belongs to.
    #[test]
    fn builds_a_table_from_forge_names() {
        let srg = "CL: bet net/minecraft/client/entity/AbstractClientPlayer\n\
                   CL: jy net/minecraft/util/ResourceLocation\n\
                   MD: bet/i ()Ljy; net/minecraft/client/entity/AbstractClientPlayer/func_110306_p ()Lnet/minecraft/util/ResourceLocation;\n\
                   MD: bet/k ()Ljy; net/minecraft/client/entity/AbstractClientPlayer/func_110303_q ()Lnet/minecraft/util/ResourceLocation;\n\
                   FD: ave/h net/minecraft/client/Minecraft/field_71439_g\n";
        let methods = "searge,name,side,desc\n\
                       func_110306_p,getLocationSkin,0,\n\
                       func_110303_q,getLocationCape,0,\n";
        let fields = "searge,name,side,desc\n\
                      field_71439_g,thePlayer,0,\n";

        let names = build_mcp_names(srg, methods, fields);

        assert_eq!(
            names
                .classes
                .get("net.minecraft.client.entity.AbstractClientPlayer"),
            Some(&"bet".to_owned())
        );
        assert_eq!(
            names.classes.get("net.minecraft.util.ResourceLocation"),
            Some(&"jy".to_owned())
        );
        assert_eq!(
            names.methods.get(&(
                "net.minecraft.client.entity.AbstractClientPlayer".to_owned(),
                "getLocationSkin".to_owned()
            )),
            Some(&"i".to_owned())
        );
        assert_eq!(
            names.methods.get(&(
                "net.minecraft.client.entity.AbstractClientPlayer".to_owned(),
                "getLocationCape".to_owned()
            )),
            Some(&"k".to_owned())
        );
        assert_eq!(
            names
                .fields
                .get(&("net.minecraft.client.Minecraft".to_owned(), "thePlayer".to_owned())),
            Some(&"h".to_owned())
        );
    }

    /// A readable name shared by overloads has to keep every SRG id: picking the
    /// first one maps `scale(float, float, float)` to the `double` overload, and
    /// the agent's shape lookup then finds nothing.
    #[test]
    fn keeps_every_overload_of_a_legacy_member() {
        let srg = "CL: bfl net/minecraft/client/renderer/GlStateManager\n\
                   MD: bfl/a (DDD)V net/minecraft/client/renderer/GlStateManager/func_179139_a (DDD)V\n\
                   MD: bfl/a (FFF)V net/minecraft/client/renderer/GlStateManager/func_179152_a (FFF)V\n";
        let methods = "searge,name,side,desc\n\
                       func_179139_a,scale,0,\n\
                       func_179152_a,scale,0,\n";
        let fields = "searge,name,side,desc\n";

        let names = build_mcp_names(srg, methods, fields);
        let owner = "net.minecraft.client.renderer.GlStateManager".to_owned();

        // A vanilla client runs both overloads under the same notch name.
        assert_eq!(
            names
                .methods
                .get(&(owner.clone(), "scale".to_owned())),
            Some(&"a".to_owned())
        );

        let forge = forge_legacy_table(&names);

        assert_eq!(
            forge.methods.get(&(owner, "scale".to_owned())),
            Some(&"func_179139_a|func_179152_a".to_owned())
        );
    }

    /// A legacy model part unwraps every box from one atlas offset, so the wing
    /// rig needs the fields that place a box on its own atlas spot.
    #[test]
    fn maps_the_atlas_offset_of_a_legacy_model_part() {
        let srg = "CL: bct net/minecraft/client/model/ModelRenderer\n\
                   FD: bct/r net/minecraft/client/model/ModelRenderer/field_78803_o\n\
                   FD: bct/s net/minecraft/client/model/ModelRenderer/field_78813_p\n";
        let methods = "searge,name,side,desc\n";
        let fields = "searge,name,side,desc\n\
                      field_78803_o,textureOffsetX,0,\n\
                      field_78813_p,textureOffsetY,0,\n";

        let names = build_mcp_names(srg, methods, fields);
        let owner = "net.minecraft.client.model.ModelRenderer".to_owned();

        assert_eq!(
            names
                .fields
                .get(&(owner.clone(), "textureOffsetX".to_owned())),
            Some(&"r".to_owned())
        );
        assert_eq!(
            names.fields.get(&(owner.clone(), "textureOffsetY".to_owned())),
            Some(&"s".to_owned())
        );

        let forge = forge_legacy_table(&names);

        assert_eq!(
            forge.fields.get(&(owner, "textureOffsetX".to_owned())),
            Some(&"field_78803_o".to_owned())
        );
    }
}
