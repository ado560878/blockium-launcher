use crate::analytics::{self, AppEventType};
use crate::state::{CacheBehaviour, CachedEntry};
use crate::util::fetch::{FetchSemaphore, fetch_advanced};
use chrono::{DateTime, Duration, TimeZone, Utc};
use reqwest::Method;
use serde::{Deserialize, Serialize};
use sqlx::{Sqlite, SqlitePool};
use std::sync::OnceLock;

#[derive(Serialize, Deserialize, Clone, Debug)]
pub struct ModrinthCredentials {
    pub session: String,
    pub expires: DateTime<Utc>,
    pub user_id: String,
    pub active: bool,
}

impl ModrinthCredentials {
    /// Blockium website accounts are stored in the same table as Modrinth
    /// accounts but their session token is only valid on the Blockium site.
    pub fn is_blockium(&self) -> bool {
        is_blockium_user_id(&self.user_id)
    }

    /// Credentials for Modrinth services only. Website sessions are filtered
    /// out so they can never be sent to a Modrinth endpoint.
    pub async fn get_modrinth(
        exec: impl sqlx::Executor<'_, Database = sqlx::Sqlite> + Copy,
        semaphore: &FetchSemaphore,
    ) -> crate::Result<Option<Self>> {
        Ok(Self::get_and_refresh(exec, semaphore)
            .await?
            .filter(|credentials| !credentials.is_blockium()))
    }

    pub async fn get_and_refresh(
        exec: impl sqlx::Executor<'_, Database = sqlx::Sqlite> + Copy,
        semaphore: &FetchSemaphore,
    ) -> crate::Result<Option<Self>> {
        let creds = Self::get_active(exec).await?;

        if let Some(creds) = creds {
            if is_blockium_user_id(&creds.user_id) {
                return Self::refresh_blockium_credentials(
                    creds, semaphore, exec,
                )
                .await;
            }

            let mut creds = creds;

            if creds.expires < Utc::now() {
                #[derive(Deserialize)]
                struct Session {
                    session: String,
                }

                let resp = fetch_advanced(
                    Method::POST,
                    concat!(env!("MODRINTH_API_URL"), "session/refresh"),
                    None,
                    None,
                    Some(("Authorization", &*creds.session)),
                    None,
                    None,
                    Some("/v2/session/refresh"),
                    semaphore,
                    exec,
                )
                .await
                .ok()
                .and_then(|resp| serde_json::from_slice::<Session>(&resp).ok());

                if let Some(value) = resp {
                    creds.session = value.session;
                    creds.expires = Utc::now() + Duration::weeks(2);
                    creds.upsert(exec).await?;

                    Ok(Some(creds))
                } else {
                    Self::remove(&creds.user_id, exec).await?;

                    analytics::add_event(
                        "Generic",
                        AppEventType::ModrinthSignOut {
                            is_refresh_failed: true,
                        },
                    );

                    Ok(None)
                }
            } else {
                Ok(Some(creds))
            }
        } else {
            Ok(None)
        }
    }

    /// Revalidates a Blockium website session. The site owns the session
    /// lifetime, so the launcher asks the site instead of refreshing it
    /// locally.
    async fn refresh_blockium_credentials(
        mut creds: Self,
        semaphore: &FetchSemaphore,
        exec: impl sqlx::Executor<'_, Database = sqlx::Sqlite> + Copy,
    ) -> crate::Result<Option<Self>> {
        match fetch_blockium_site_user(&creds.session, semaphore, exec).await {
            Ok(Some(user)) => {
                creds.expires = Utc::now() + Duration::weeks(2);
                creds.upsert(exec).await?;
                store_blockium_profile(&user.to_profile(), exec).await?;
                Ok(Some(creds))
            }
            Ok(None) => {
                Self::remove(&creds.user_id, exec).await?;
                analytics::add_event(
                    "Generic",
                    AppEventType::ModrinthSignOut {
                        is_refresh_failed: true,
                    },
                );
                Ok(None)
            }
            // A network problem is not a reason to drop the account.
            Err(error) => Err(error),
        }
    }

    pub async fn get_active(
        exec: impl sqlx::Executor<'_, Database = sqlx::Sqlite>,
    ) -> crate::Result<Option<Self>> {
        let res = sqlx::query!(
            "
            SELECT
                id, active, session_id, expires
            FROM modrinth_users
            WHERE active = TRUE
            "
        )
        .fetch_optional(exec)
        .await?;

        Ok(res.map(|x| Self {
            session: x.session_id,
            expires: Utc
                .timestamp_opt(x.expires, 0)
                .single()
                .unwrap_or_else(Utc::now),
            user_id: x.id,
            active: x.active == 1,
        }))
    }

    pub async fn get_active_user_id(
        exec: impl sqlx::Executor<'_, Database = sqlx::Sqlite>,
    ) -> crate::Result<Option<String>> {
        Ok(Self::get_active(exec)
            .await?
            .map(|credentials| credentials.user_id))
    }

    pub async fn get_all(
        exec: impl sqlx::Executor<'_, Database = sqlx::Sqlite>,
    ) -> crate::Result<Vec<Self>> {
        let res = sqlx::query!(
            "
            SELECT
                id, active, session_id, expires
            FROM modrinth_users
            ORDER BY rowid
            "
        )
        .fetch_all(exec)
        .await?;

        Ok(res
            .into_iter()
            .map(|x| Self {
                session: x.session_id,
                expires: Utc
                    .timestamp_opt(x.expires, 0)
                    .single()
                    .unwrap_or_else(Utc::now),
                user_id: x.id,
                active: x.active == 1,
            })
            .collect())
    }

    pub async fn upsert(
        &self,
        exec: impl sqlx::Executor<'_, Database = sqlx::Sqlite> + Copy,
    ) -> crate::Result<()> {
        let expires = self.expires.timestamp();

        if self.active {
            Self::deactivate_all(exec).await?;
        }

        sqlx::query!(
            "
            INSERT INTO modrinth_users (id, active, session_id, expires)
            VALUES ($1, $2, $3, $4)
            ON CONFLICT (id) DO UPDATE SET
                active = $2,
                session_id = $3,
                expires = $4
            ",
            self.user_id,
            self.active,
            self.session,
            expires,
        )
        .execute(exec)
        .await?;

        Ok(())
    }

    pub async fn deactivate_all(
        exec: impl sqlx::Executor<'_, Database = sqlx::Sqlite>,
    ) -> crate::Result<()> {
        sqlx::query!(
            "
                UPDATE modrinth_users
                SET active = FALSE
                "
        )
        .execute(exec)
        .await?;

        Ok(())
    }

    pub async fn remove(
        user_id: &str,
        exec: impl sqlx::Executor<'_, Database = sqlx::Sqlite>,
    ) -> crate::Result<()> {
        sqlx::query!(
            "
            DELETE FROM modrinth_users WHERE id = $1
            ",
            user_id,
        )
        .execute(exec)
        .await?;

        Ok(())
    }

    pub(crate) async fn refresh_all(
        pool: &SqlitePool,
        fetch_semaphore: &FetchSemaphore,
    ) -> crate::Result<()> {
        let all = Self::get_all(pool).await?;

        let user_ids = all.into_iter().map(|x| x.user_id).collect::<Vec<_>>();

        CachedEntry::get_user_many(
            &user_ids.iter().map(|x| &**x).collect::<Vec<_>>(),
            Some(CacheBehaviour::Bypass),
            pool,
            fetch_semaphore,
        )
        .await?;

        Ok(())
    }
}

pub const fn get_login_url() -> &'static str {
    concat!(env!("MODRINTH_URL"), "auth/sign-in")
}

pub const fn get_signup_url() -> &'static str {
    concat!(env!("MODRINTH_URL"), "auth/sign-up")
}

/// URL of the Blockium website account flow. The launcher opens this page in an
/// embedded window, which shares its cookie jar with the app, so the Discord
/// session cookie issued by the site can be read back and validated.
pub fn get_blockium_account_url() -> String {
    format!("{}/api/auth/login?launcher=true", blockium_site_origin())
}

/// Origin used by the website API. Kept separate from the API URL so the
/// launcher never sends a website session to the Modrinth API.
///
/// The build's `MODRINTH_URL` is the default. Setting the `BLOCKIUM_SITE_URL`
/// environment variable when launching the app points every website request
/// (sign-in, profile/VIP refresh, capes) at another deployment, which is how
/// the launcher is tested against a local site before it is published.
pub fn blockium_site_origin() -> &'static str {
    static ORIGIN: OnceLock<String> = OnceLock::new();
    ORIGIN.get_or_init(|| {
        if let Ok(runtime) = std::env::var("BLOCKIUM_SITE_URL") {
            let runtime = runtime.trim().trim_end_matches('/');
            if !runtime.is_empty() {
                return runtime.to_string();
            }
        }
        let url = env!("MODRINTH_URL");
        url.strip_suffix('/').unwrap_or(url).to_string()
    })
}

/// Shape of the site's `vip` field. Deployments may send either a boolean
/// (`"vip": true`) or the membership record itself
/// (`"vip": {"active": true, "tier": "VIP", "lifetime": false, "expiresAt": ...}`);
/// both are accepted so the launcher mirrors whatever `/api/me` says.
#[derive(Serialize, Deserialize, Clone, Debug)]
#[serde(untagged)]
pub enum BlockiumVipField {
    Flag(bool),
    Detail(BlockiumVipDetail),
}

#[derive(Serialize, Deserialize, Clone, Debug, Default)]
#[serde(rename_all = "camelCase")]
pub struct BlockiumVipDetail {
    #[serde(default)]
    pub active: Option<bool>,
    #[serde(default)]
    pub tier: Option<String>,
    #[serde(default)]
    pub lifetime: Option<bool>,
    #[serde(
        default,
        alias = "until",
        alias = "expires_at",
        alias = "expires",
        alias = "vip_until",
        alias = "vipUntil"
    )]
    pub expires_at: Option<i64>,
}

/// Membership timestamps appear as Unix seconds on some endpoints and as
/// milliseconds on others; normalise to seconds.
fn vip_unix_seconds(value: i64) -> i64 {
    if value > 100_000_000_000 {
        value / 1000
    } else {
        value
    }
}

#[derive(Serialize, Deserialize, Clone, Debug)]
#[serde(rename_all = "camelCase")]
pub struct BlockiumSiteUser {
    pub id: String,
    pub username: String,
    pub global_name: Option<String>,
    pub avatar_url: Option<String>,
    pub provider: Option<String>,
    pub admin: Option<bool>,
    pub banned: Option<bool>,
    /// VIP membership is owned by the site: an admin grant or a shop purchase
    /// sets these fields, and the launcher only mirrors what `/api/me` says.
    #[serde(default)]
    pub vip: Option<BlockiumVipField>,
    #[serde(default, alias = "vip_tier")]
    pub vip_tier: Option<String>,
    /// Unix seconds (or milliseconds) when the timed VIP ends; `None` for
    /// lifetime members.
    #[serde(default, alias = "vip_until")]
    pub vip_until: Option<i64>,
    #[serde(default, alias = "vip_lifetime")]
    pub vip_lifetime: Option<bool>,
}

#[derive(Deserialize)]
struct BlockiumMeResponse {
    user: Option<BlockiumSiteUser>,
    /// Some deployments attach the membership next to the user instead of
    /// inside it.
    #[serde(default)]
    vip: Option<BlockiumVipField>,
}

impl BlockiumMeResponse {
    fn into_user(self) -> Option<BlockiumSiteUser> {
        let mut user = self.user.filter(|user| !user.banned.unwrap_or(false));
        if let Some(user) = user.as_mut() {
            if user.vip.is_none() {
                user.vip = self.vip;
            }
        }
        user
    }
}

/// Profile shape the launcher UI consumes. Field names and value formats match
/// the user payload the app already renders.
#[derive(Serialize, Deserialize, Clone, Debug)]
pub struct BlockiumProfile {
    pub id: String,
    pub username: String,
    pub name: Option<String>,
    pub avatar_url: Option<String>,
    pub bio: Option<String>,
    pub created: String,
    pub role: String,
    pub badges: u32,
    /// True while the account has an active or lifetime VIP membership. Only
    /// the site decides this; the launcher never derives it locally.
    #[serde(default)]
    pub vip: bool,
    /// `"VIP"` or `"VIP+"`, as granted by the site.
    #[serde(default)]
    pub vip_tier: Option<String>,
    /// Unix seconds when the membership ends, or `None` for lifetime VIP.
    #[serde(default)]
    pub vip_until: Option<i64>,
    #[serde(default)]
    pub vip_lifetime: bool,
    /// `"discord"` for Discord sign-in, `"password"` for site username +
    /// password accounts. The account menu shows the Discord logo for Discord
    /// accounts and the worn skin's head for password accounts.
    #[serde(default)]
    pub provider: Option<String>,
}

const BLOCKIUM_PROFILE_KEY: &str = "blockium_profile";

impl BlockiumSiteUser {
    fn vip_detail(&self) -> Option<&BlockiumVipDetail> {
        match &self.vip {
            Some(BlockiumVipField::Detail(detail)) => Some(detail),
            _ => None,
        }
    }

    fn vip_flag(&self) -> Option<bool> {
        match &self.vip {
            Some(BlockiumVipField::Flag(flag)) => Some(*flag),
            Some(BlockiumVipField::Detail(detail)) => detail.active,
            None => None,
        }
    }

    pub fn vip_tier(&self) -> Option<String> {
        self.vip_tier
            .clone()
            .or_else(|| self.vip_detail().and_then(|detail| detail.tier.clone()))
            .filter(|tier| !tier.is_empty())
    }

    pub fn vip_until(&self) -> Option<i64> {
        self.vip_until
            .or_else(|| self.vip_detail().and_then(|detail| detail.expires_at))
            .map(vip_unix_seconds)
    }

    pub fn vip_lifetime(&self) -> bool {
        self.vip_lifetime
            .or_else(|| self.vip_detail().and_then(|detail| detail.lifetime))
            .unwrap_or(false)
    }

    pub fn is_vip(&self) -> bool {
        self.vip_flag().unwrap_or(false)
            || self.vip_lifetime()
            || self.vip_until().is_some_and(|until| until > Utc::now().timestamp())
    }

    pub fn to_profile(&self) -> BlockiumProfile {
        BlockiumProfile {
            id: blockium_user_id(&self.id),
            username: self.username.clone(),
            name: self.global_name.clone(),
            avatar_url: self.avatar_url.clone(),
            bio: None,
            created: Utc::now().to_rfc3339(),
            role: if self.admin.unwrap_or(false) {
                "admin".to_string()
            } else {
                "developer".to_string()
            },
            badges: 0,
            vip: self.is_vip(),
            vip_tier: self.vip_tier(),
            vip_until: self.vip_until(),
            vip_lifetime: self.vip_lifetime(),
            provider: self.provider.clone(),
        }
    }
}

pub async fn store_blockium_profile(
    profile: &BlockiumProfile,
    exec: impl sqlx::Executor<'_, Database = Sqlite>,
) -> crate::Result<()> {
    let json = serde_json::to_string(profile)?;
    sqlx::query(
        "
        INSERT INTO app_metadata (key, value, updated_at)
        VALUES (?, ?, unixepoch())
        ON CONFLICT(key) DO UPDATE SET
            value = excluded.value,
            updated_at = excluded.updated_at
        ",
    )
    .bind(BLOCKIUM_PROFILE_KEY)
    .bind(json)
    .execute(exec)
    .await?;

    Ok(())
}

pub async fn get_stored_blockium_profile(
    exec: impl sqlx::Executor<'_, Database = Sqlite>,
) -> crate::Result<Option<BlockiumProfile>> {
    let value: Option<String> = sqlx::query_scalar(
        "SELECT value FROM app_metadata WHERE key = ?",
    )
    .bind(BLOCKIUM_PROFILE_KEY)
    .fetch_optional(exec)
    .await?;

    Ok(value.and_then(|value| serde_json::from_str(&value).ok()))
}

/// Returns the cached Blockium profile for the active account.
pub async fn get_blockium_profile() -> crate::Result<Option<BlockiumProfile>> {
    let state = crate::State::get().await?;
    get_stored_blockium_profile(&state.pool).await
}

/// Refreshes the active Blockium account's profile from the website.
///
/// VIP status changes on the site while the launcher is open (an admin grants
/// it, a subscription runs out, a cape is bought), so the launcher asks the
/// site every time the profile is read instead of trusting the cached copy.
///
/// - The site knows the session: the fresh profile is cached and returned.
/// - The site rejected the session: the account is removed and `None` is
///   returned, which is the same outcome as a failed credential refresh.
/// - The site is unreachable: the cached profile is returned so an offline
///   launch and a flaky connection keep the account signed in.
pub async fn refresh_blockium_profile(
) -> crate::Result<Option<BlockiumProfile>> {
    let state = crate::State::get().await?;
    let Some(mut creds) =
        ModrinthCredentials::get_active(&state.pool).await?
    else {
        return Ok(None);
    };

    if !creds.is_blockium() {
        return get_stored_blockium_profile(&state.pool).await;
    }

    match fetch_blockium_site_user(
        &creds.session,
        &state.api_semaphore,
        &state.pool,
    )
    .await
    {
        Ok(Some(user)) => {
            let profile = user.to_profile();
            creds.expires = Utc::now() + Duration::weeks(2);
            creds.upsert(&state.pool).await?;
            store_blockium_profile(&profile, &state.pool).await?;
            Ok(Some(profile))
        }
        Ok(None) => {
            ModrinthCredentials::remove(&creds.user_id, &state.pool).await?;
            Ok(None)
        }
        Err(error) => {
            if let Some(cached) =
                get_stored_blockium_profile(&state.pool).await?
            {
                return Ok(Some(cached));
            }
            Err(error)
        }
    }
}

/// Asks the website who owns a session token. Returns `Ok(None)` when the
/// session is unknown or expired, so callers can treat it as signed out.
pub async fn fetch_blockium_site_user(
    session_token: &str,
    semaphore: &FetchSemaphore,
    exec: impl sqlx::Executor<'_, Database = sqlx::Sqlite>,
) -> crate::Result<Option<BlockiumSiteUser>> {
    let url = format!("{}/api/me", blockium_site_origin());
    let cookie = format!("blockium_session={session_token}");

    let response = fetch_advanced(
        Method::GET,
        &url,
        None,
        None,
        Some(("Cookie", &*cookie)),
        None,
        None,
        None,
        semaphore,
        exec,
    )
    .await;

    let body = match response {
        Ok(body) => body,
        Err(error) => {
            // Only an explicit rejection from the site (401/403) signs the
            // user out. Network failures, server errors and an old deployment
            // that does not serve `/api/me` keep the cached account.
            if matches!(blockium_http_status(&error), Some(401 | 403)) {
                return Ok(None);
            }
            return Err(error);
        }
    };

    let parsed: BlockiumMeResponse = match serde_json::from_slice(&body) {
        Ok(parsed) => parsed,
        Err(error) => {
            // A 200 response that is not our JSON (captive portal, old static
            // site, proxy page) is not proof that the session was revoked.
            return Err(crate::Error::msg(format!(
                "Blockium /api/me beklenmeyen yanıt döndürdü: {error}"
            )));
        }
    };

    Ok(parsed.into_user())
}

/// Revokes a website session (`POST /api/auth/logout`). The site drops every
/// session of that user, so the website and the launcher both sign out. Best
/// effort: a network failure must never block signing out of the launcher.
pub async fn revoke_blockium_session(session_token: &str) -> crate::Result<()> {
    let url = format!("{}/api/auth/logout", blockium_site_origin());
    let cookie = blockium_session_cookie(session_token);
    let client = reqwest::Client::builder()
        .timeout(std::time::Duration::from_secs(10))
        .build()?;
    // Send an explicit JSON body: without a Content-Length header some hosts
    // (e.g. the local PowerShell site server) answer 411 Length Required and the
    // session would silently stay alive.
    let response = client
        .post(&url)
        .header("Cookie", cookie)
        .header("Content-Type", "application/json")
        .body("{}")
        .send()
        .await?;
    tracing::debug!("Blockium site sign-out status: {}", response.status());
    Ok(())
}

/// Reads the HTTP status out of a failed `fetch_advanced` request. The fetch
/// layer returns either a `LabrinthError` (when the error body was JSON) or the
/// raw `reqwest::Error` from `error_for_status_ref`.
fn blockium_http_status(error: &crate::Error) -> Option<u16> {
    error.chain().find_map(|cause| {
        if let Some(error) = cause.downcast_ref::<reqwest::Error>() {
            return error.status().map(|status| status.as_u16());
        }
        cause
            .downcast_ref::<crate::error::LabrinthError>()
            .and_then(|error| error.status)
    })
}

/// Builds launcher credentials from a validated website session. The session
/// token is the website cookie, and the user id is namespaced so it cannot
/// collide with a Modrinth account id.
pub fn blockium_credentials_from_site_user(
    session_token: &str,
    user: &BlockiumSiteUser,
) -> ModrinthCredentials {
    ModrinthCredentials {
        session: session_token.to_string(),
        expires: Utc::now() + Duration::weeks(2),
        user_id: blockium_user_id(&user.id),
        active: true,
    }
}

/// Namespaced account id used for website accounts.
pub fn blockium_user_id(site_id: &str) -> String {
    format!("blockium:{site_id}")
}

pub fn is_blockium_user_id(user_id: &str) -> bool {
    user_id.starts_with("blockium:")
}

/// "Beni hatırla" tercihi: açıkken (varsayılan) hesaplar launcher kapanıp
/// açıldığında korunur; kapalıyken bir sonraki açılışta Blockium hesabı ve site
/// oturumu temizlenir.
const BLOCKIUM_REMEMBER_KEY: &str = "remember";

async fn ensure_blockium_prefs(
    exec: impl sqlx::Executor<'_, Database = Sqlite> + Copy,
) -> crate::Result<()> {
    sqlx::query(
        "CREATE TABLE IF NOT EXISTS blockium_prefs (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)",
    )
    .execute(exec)
    .await?;
    Ok(())
}

pub async fn set_blockium_remember(
    remember: bool,
    exec: impl sqlx::Executor<'_, Database = Sqlite> + Copy,
) -> crate::Result<()> {
    ensure_blockium_prefs(exec).await?;
    sqlx::query(
        "INSERT INTO blockium_prefs (key, value) VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value",
    )
    .bind(BLOCKIUM_REMEMBER_KEY)
    .bind(if remember { "1" } else { "0" })
    .execute(exec)
    .await?;
    Ok(())
}

pub async fn blockium_remember_enabled(
    exec: impl sqlx::Executor<'_, Database = Sqlite> + Copy,
) -> crate::Result<bool> {
    ensure_blockium_prefs(exec).await?;
    let value: Option<String> = sqlx::query_scalar(
        "SELECT value FROM blockium_prefs WHERE key = ?",
    )
    .bind(BLOCKIUM_REMEMBER_KEY)
    .fetch_optional(exec)
    .await?;
    Ok(value.as_deref() != Some("0"))
}

/// Uygulama açılırken çağrılır: "Beni hatırla" kapalıysa kayıtlı Blockium
/// hesabını siler ve site oturumunu iptal eder, böylece giriş ekranı görünür.
/// Minecraft kurulumları, dünyalar ve ayarlar korunur.
pub async fn enforce_blockium_remember_on_startup(
    exec: impl sqlx::Executor<'_, Database = Sqlite> + Copy,
) -> crate::Result<()> {
    if blockium_remember_enabled(exec).await? {
        return Ok(());
    }
    let Some(creds) = ModrinthCredentials::get_active(exec).await? else {
        return Ok(());
    };
    if !creds.is_blockium() {
        return Ok(());
    }
    if let Err(error) = revoke_blockium_session(&creds.session).await {
        tracing::warn!(
            "Blockium site session could not be revoked on startup: {error}"
        );
    }
    ModrinthCredentials::remove(&creds.user_id, exec).await?;
    Ok(())
}

pub async fn finish_blockium_login_flow(
    session_token: &str,
    semaphore: &FetchSemaphore,
    exec: impl sqlx::Executor<'_, Database = Sqlite> + Copy,
) -> crate::Result<Option<ModrinthCredentials>> {
    let Some(user) =
        fetch_blockium_site_user(session_token, semaphore, exec).await?
    else {
        return Ok(None);
    };

    let credentials =
        blockium_credentials_from_site_user(session_token, &user);
    credentials.upsert(exec).await?;
    store_blockium_profile(&user.to_profile(), exec).await?;

    Ok(Some(credentials))
}

pub async fn finish_login_flow(
    code: &str,
    semaphore: &FetchSemaphore,
    exec: impl sqlx::Executor<'_, Database = sqlx::Sqlite>,
) -> crate::Result<ModrinthCredentials> {
    // The authorization code actually is the access token, since labrinth doesn't
    // issue separate authorization codes. Therefore, this is equivalent to an
    // implicit OAuth grant flow, and no additional exchanging or finalization is
    // needed. TODO not do this for the reasons outlined at
    // https://oauth.net/2/grant-types/implicit/

    let info = fetch_info(code, semaphore, exec).await?;

    Ok(ModrinthCredentials {
        session: code.to_string(),
        expires: Utc::now() + Duration::weeks(2),
        user_id: info.id,
        active: true,
    })
}

/// A cape owned by the website account. Cape textures published by the site
/// are 64x32 Minecraft cape textures, served from `/api/capes/<id>.png`.
#[derive(Serialize, Deserialize, Clone, Debug)]
#[serde(rename_all = "camelCase")]
pub struct BlockiumSiteCape {
    pub id: u32,
    pub name: String,
    pub url: String,
    #[serde(default)]
    pub vip_only: bool,
    pub equipped: bool,
}

#[derive(Deserialize)]
struct BlockiumCapesResponse {
    #[serde(default)]
    capes: Vec<BlockiumSiteCape>,
}

fn blockium_session_cookie(session_token: &str) -> String {
    format!("blockium_session={session_token}")
}

async fn blockium_capes_request(
    session_token: &str,
    json_body: Option<serde_json::Value>,
    semaphore: &FetchSemaphore,
    exec: impl sqlx::Executor<'_, Database = Sqlite>,
) -> crate::Result<Vec<BlockiumSiteCape>> {
    let url = format!("{}/api/capes", blockium_site_origin());
    let cookie = blockium_session_cookie(session_token);

    let method = if json_body.is_some() {
        Method::POST
    } else {
        Method::GET
    };

    let body = fetch_advanced(
        method,
        &url,
        None,
        json_body,
        Some(("Cookie", &*cookie)),
        None,
        None,
        None,
        semaphore,
        exec,
    )
    .await?;

    let parsed: BlockiumCapesResponse = serde_json::from_slice(&body)?;
    Ok(parsed.capes)
}

/// Lists the capes owned by the signed-in website account.
pub async fn fetch_blockium_site_capes(
    session_token: &str,
    semaphore: &FetchSemaphore,
    exec: impl sqlx::Executor<'_, Database = Sqlite>,
) -> crate::Result<Vec<BlockiumSiteCape>> {
    blockium_capes_request(session_token, None, semaphore, exec).await
}

/// Equips (or clears, with `None`) a website cape. The site answers the write
/// with an acknowledgement, so the resulting state is read back from the site
/// instead of being assumed; the launcher and the website can never drift.
pub async fn set_blockium_site_cape(
    session_token: &str,
    cape_id: Option<u32>,
    semaphore: &FetchSemaphore,
    exec: impl sqlx::Executor<'_, Database = Sqlite> + Copy,
) -> crate::Result<Vec<BlockiumSiteCape>> {
    let url = format!("{}/api/capes", blockium_site_origin());
    let cookie = blockium_session_cookie(session_token);

    fetch_advanced(
        Method::POST,
        &url,
        None,
        Some(serde_json::json!({ "capeId": cape_id })),
        Some(("Cookie", &*cookie)),
        None,
        None,
        None,
        semaphore,
        exec,
    )
    .await?;

    fetch_blockium_site_capes(session_token, semaphore, exec).await
}

// ---------- Oyuncu görünümleri (skin / pelerin / kanat) ----------
//
// Uygulamayı kullanan herkes birbirinin görünümünü görsün diye launcher,
// takılı skin + pelerin + kanadı siteye yayınlar (`POST /api/me/cosmetics`)
// ve oyuncu listesini site API'sinden okur (`GET /api/cosmetics`). Pelerin ve
// kanat dokuları launcher'daki katalogdan gelir; siteye sadece kimlikleri
// ve skin PNG'si gider.

#[derive(Serialize, Deserialize, Clone, Debug)]
#[serde(rename_all = "camelCase")]
pub struct BlockiumCosmeticsCape {
    /// `"site"` (sitedeki pelerin galerisi), `"local"` (launcher'daki hazır
    /// pelerin) ya da `"vip"`.
    pub kind: String,
    pub id: String,
    #[serde(default)]
    pub name: String,
    /// `data:image/png;base64,...` biçiminde pelerin dokusu (64x32 ya da 512x256).
    /// Diğer oyuncuların oyun içi ajanı bu PNG'yi siteden indirir.
    #[serde(default)]
    pub texture: Option<String>,
}

#[derive(Serialize, Deserialize, Clone, Debug)]
#[serde(rename_all = "camelCase")]
pub struct BlockiumCosmeticsWings {
    pub id: String,
    #[serde(default)]
    pub name: String,
    /// `data:image/png;base64,...` biçiminde 128x128 kanat atlası.
    #[serde(default)]
    pub texture: Option<String>,
}

#[derive(Serialize, Deserialize, Clone, Debug, Default)]
#[serde(rename_all = "camelCase")]
pub struct BlockiumCosmeticsPayload {
    /// Görünümün oyun içinde çizileceği Minecraft kullanıcı adı.
    #[serde(default)]
    pub player: Option<String>,
    /// `data:image/png;base64,...` biçiminde 64x64 ya da 64x32 skin dokusu.
    #[serde(default)]
    pub skin: Option<String>,
    #[serde(default)]
    pub slim: bool,
    #[serde(default)]
    pub cape: Option<BlockiumCosmeticsCape>,
    #[serde(default)]
    pub wings: Option<BlockiumCosmeticsWings>,
    #[serde(default)]
    pub wings_open: bool,
    #[serde(default = "default_wing_speed")]
    pub wing_speed: f64,
}

fn default_wing_speed() -> f64 {
    1.0
}

/// `/api/cosmetics` listesindeki tek oyuncu.
#[derive(Serialize, Deserialize, Clone, Debug)]
#[serde(rename_all = "camelCase")]
pub struct BlockiumPlayer {
    pub id: String,
    #[serde(default)]
    pub username: String,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub avatar_url: Option<String>,
    #[serde(default)]
    pub provider: Option<String>,
    #[serde(default)]
    pub vip: bool,
    #[serde(default)]
    pub vip_tier: Option<String>,
    #[serde(default)]
    pub slim: bool,
    #[serde(default)]
    pub has_skin: bool,
    #[serde(default)]
    pub skin_url: Option<String>,
    #[serde(default)]
    pub cape: Option<BlockiumCosmeticsCape>,
    #[serde(default)]
    pub wings: Option<BlockiumCosmeticsWings>,
    #[serde(default)]
    pub updated_at: i64,
}

#[derive(Deserialize)]
struct BlockiumPlayersResponse {
    #[serde(default)]
    players: Vec<BlockiumPlayer>,
}

/// Publishes the active account's worn look to the site so other Blockium
/// players can see it in the launcher.
pub async fn post_blockium_cosmetics(
    session_token: &str,
    payload: &BlockiumCosmeticsPayload,
    semaphore: &FetchSemaphore,
    exec: impl sqlx::Executor<'_, Database = Sqlite>,
) -> crate::Result<()> {
    let url = format!("{}/api/me/cosmetics", blockium_site_origin());
    let cookie = blockium_session_cookie(session_token);
    let body = serde_json::to_value(payload)?;

    fetch_advanced(
        Method::POST,
        &url,
        None,
        Some(body),
        Some(("Cookie", &*cookie)),
        None,
        None,
        None,
        semaphore,
        exec,
    )
    .await?;

    Ok(())
}

/// Public player list: everyone using the launcher with a published look.
pub async fn fetch_blockium_players(
    semaphore: &FetchSemaphore,
    exec: impl sqlx::Executor<'_, Database = Sqlite>,
) -> crate::Result<Vec<BlockiumPlayer>> {
    let url = format!("{}/api/cosmetics", blockium_site_origin());
    let body = fetch_advanced(
        Method::GET,
        &url,
        None,
        None,
        None,
        None,
        None,
        None,
        semaphore,
        exec,
    )
    .await?;
    let parsed: BlockiumPlayersResponse = serde_json::from_slice(&body)?;
    Ok(parsed.players)
}

/// Downloads a player's skin texture and returns it as a `data:` URL the
/// launcher's skin renderer can use directly.
pub async fn fetch_blockium_player_skin(
    player_id: &str,
    semaphore: &FetchSemaphore,
    exec: impl sqlx::Executor<'_, Database = Sqlite>,
) -> crate::Result<String> {
    if player_id.is_empty()
        || player_id.len() > 25
        || !player_id.chars().all(|c| c.is_ascii_digit())
    {
        return Err(crate::Error::msg(
            "geçersiz oyuncu kimliği".to_string(),
        ));
    }
    let url = format!(
        "{}/api/cosmetics/{}/skin.png",
        blockium_site_origin(),
        player_id
    );
    let bytes = fetch_advanced(
        Method::GET,
        &url,
        None,
        None,
        None,
        None,
        None,
        None,
        semaphore,
        exec,
    )
    .await?;
    use base64::Engine as _;
    let encoded = base64::engine::general_purpose::STANDARD.encode(&bytes);
    Ok(format!("data:image/png;base64,{encoded}"))
}

async fn fetch_info(
    token: &str,
    semaphore: &FetchSemaphore,
    exec: impl sqlx::Executor<'_, Database = sqlx::Sqlite>,
) -> crate::Result<crate::state::cache::User> {
    let result = fetch_advanced(
        Method::GET,
        concat!(env!("MODRINTH_API_URL"), "user"),
        None,
        None,
        Some(("Authorization", token)),
        None,
        None,
        Some("/v2/user"),
        semaphore,
        exec,
    )
    .await?;
    let value = serde_json::from_slice(&result)?;

    Ok(value)
}

#[cfg(test)]
mod blockium_vip_tests {
    use super::*;

    fn parse_profile(json: &str) -> BlockiumProfile {
        let parsed: BlockiumMeResponse = serde_json::from_str(json).unwrap();
        parsed.into_user().unwrap().to_profile()
    }

    #[test]
    fn accepts_boolean_vip_flag() {
        let profile = parse_profile(r#"{"user":{"id":"1","username":"a","vip":true}}"#);
        assert!(profile.vip);
        assert_eq!(profile.vip_tier, None);
    }

    #[test]
    fn accepts_vip_object_with_millisecond_expiry() {
        let future_ms = (Utc::now().timestamp() + 3600) * 1000;
        let json = format!(
            r#"{{"user":{{"id":"1","username":"a","vip":{{"active":true,"tier":"VIP","lifetime":false,"expiresAt":{future_ms}}}}}}}"#
        );
        let profile = parse_profile(&json);
        assert!(profile.vip);
        assert_eq!(profile.vip_tier.as_deref(), Some("VIP"));
        assert!(!profile.vip_lifetime);
        assert_eq!(profile.vip_until, Some(future_ms / 1000));
    }

    #[test]
    fn accepts_snake_case_and_lifetime() {
        let profile = parse_profile(
            r#"{"user":{"id":"1","username":"a","vip_tier":"VIP+","vip_lifetime":true}}"#,
        );
        assert!(profile.vip);
        assert_eq!(profile.vip_tier.as_deref(), Some("VIP+"));
        assert!(profile.vip_lifetime);
    }

    #[test]
    fn accepts_top_level_vip_and_rejects_expired_membership() {
        let past = Utc::now().timestamp() - 3600;
        let json = format!(
            r#"{{"user":{{"id":"1","username":"a"}},"vip":{{"active":false,"tier":"VIP","expiresAt":{past}}}}}"#
        );
        assert!(!parse_profile(&json).vip);

        let profile = parse_profile(
            r#"{"user":{"id":"1","username":"a"},"vip":{"active":true,"tier":"VIP"}}"#,
        );
        assert!(profile.vip);
        assert_eq!(profile.vip_tier.as_deref(), Some("VIP"));
    }
}
