use crate::analytics::{self, AppEventType};
use crate::state::{FeatureFlag, ModrinthCredentials, Settings};
use anyhow::bail;
use serde::Deserialize;

pub use crate::state::{
    BlockiumCosmeticsCape, BlockiumCosmeticsPayload, BlockiumCosmeticsWings,
    BlockiumPlayer, BlockiumProfile, BlockiumSiteCape, blockium_site_origin,
    get_blockium_account_url, get_blockium_profile, is_blockium_user_id,
    refresh_blockium_profile, revoke_blockium_session,
};
const LOCALHOST_LOGIN_URL: &str = "http://localhost:3000/auth/sign-in";
const LOCALHOST_SIGNUP_URL: &str = "http://localhost:3000/auth/sign-up";

/// Analytics source of Modrinth account events.

#[derive(Clone, Copy, Debug, Deserialize)]
#[serde(rename_all = "kebab-case")]
pub enum ModrinthAuthFlow {
    SignIn,
    SignUp,
}

#[tracing::instrument]
pub async fn authenticate_begin_flow(
    flow: ModrinthAuthFlow,
) -> crate::Result<&'static str> {
    let state = crate::State::get().await?;
    let settings = Settings::get(&state.pool).await?;
    let use_localhost = settings
        .feature_flags
        .get(&FeatureFlag::LocalhostSignIn)
        .copied()
        .unwrap_or(false);

    Ok(match (use_localhost, flow) {
        (true, ModrinthAuthFlow::SignIn) => LOCALHOST_LOGIN_URL,
        (true, ModrinthAuthFlow::SignUp) => LOCALHOST_SIGNUP_URL,
        (false, ModrinthAuthFlow::SignIn) => crate::state::get_login_url(),
        (false, ModrinthAuthFlow::SignUp) => crate::state::get_signup_url(),
    })
}

#[tracing::instrument]
pub async fn authenticate_finish_flow(
    code: &str,
) -> crate::Result<ModrinthCredentials> {
    let state = crate::State::get().await?;

    let creds = crate::state::finish_login_flow(
        code,
        &state.api_semaphore,
        &state.pool,
    )
    .await?;

    creds.upsert(&state.pool).await?;

    if let Err(error) =
        crate::onboarding_checklist::mark_logged_into_modrinth().await
    {
        tracing::warn!(
            "Failed to mark Modrinth login in onboarding checklist: {error}"
        );
    }

    reconnect_friends(&state).await?;

    Ok(creds)
}

/// Completes a sign-in started from the Blockium website. The website session
/// is validated by the site API before it becomes the launcher account.
#[tracing::instrument]
pub async fn authenticate_finish_blockium_flow(
    session_token: &str,
    remember: bool,
) -> crate::Result<Option<ModrinthCredentials>> {
    let state = crate::State::get().await?;
    let creds = crate::state::finish_blockium_login_flow(
        session_token,
        &state.api_semaphore,
        &state.pool,
    )
    .await?;

    if creds.is_some()
        && let Err(error) =
            crate::onboarding_checklist::mark_logged_into_modrinth().await
    {
        tracing::warn!(
            "Failed to mark Blockium login in onboarding checklist: {error}"
        );
    }

    if creds.is_some() {
        crate::state::set_blockium_remember(remember, &state.pool).await?;
        reconnect_friends(&state).await?;
    }

    Ok(creds)
}

#[derive(Deserialize)]
struct BlockiumPasswordReply {
    token: Option<String>,
    error: Option<String>,
    message: Option<String>,
}

/// Signs in to (or registers on) the Blockium website with a username and
/// password. The site answers with a session token, which is then validated
/// and stored exactly like a session obtained from the embedded sign-in
/// window, so VIP status and capes keep coming from the site.
#[tracing::instrument(skip(password))]
pub async fn authenticate_blockium_password_flow(
    register: bool,
    username: &str,
    password: &str,
    display_name: Option<&str>,
    remember: bool,
) -> crate::Result<ModrinthCredentials> {
    let state = crate::State::get().await?;
    let endpoint = if register { "register" } else { "login" };
    let url = format!("{}/api/auth/{endpoint}", blockium_site_origin());

    let mut payload = serde_json::json!({
        "username": username,
        "password": password,
    });
    if register
        && let Some(name) =
            display_name.map(str::trim).filter(|name| !name.is_empty())
    {
        payload["displayName"] = serde_json::Value::String(name.to_string());
    }

    let client = reqwest::Client::builder()
        .timeout(std::time::Duration::from_secs(25))
        .build()
        .map_err(|error| {
            crate::Error::msg(format!(
                "Blockium sitesine bağlanılamadı: {error}"
            ))
        })?;
    let response = client
        .post(&url)
        .json(&payload)
        .send()
        .await
        .map_err(|_| {
            crate::Error::msg(
                "Blockium sitesine ulaşılamadı. İnternet bağlantını kontrol edip tekrar dene.".to_string(),
            )
        })?;
    let status = response.status();
    let body = response.text().await.unwrap_or_default();
    let reply: BlockiumPasswordReply = serde_json::from_str(&body).unwrap_or(
        BlockiumPasswordReply {
            token: None,
            error: None,
            message: None,
        },
    );

    if !status.is_success() {
        let message = reply
            .error
            .or(reply.message)
            .filter(|message| !message.trim().is_empty())
            .unwrap_or_else(|| {
                format!("Blockium sitesi isteği reddetti ({status}).")
            });
        return Err(crate::Error::msg(message));
    }

    let token = reply.token.filter(|token| !token.is_empty()).ok_or_else(|| {
        crate::Error::msg(
            "Blockium sitesi oturum anahtarı döndürmedi.".to_string(),
        )
    })?;

    let creds = crate::state::finish_blockium_login_flow(
        &token,
        &state.api_semaphore,
        &state.pool,
    )
    .await?
    .ok_or_else(|| {
        crate::Error::msg("Blockium oturumu doğrulanamadı.".to_string())
    })?;

    if let Err(error) =
        crate::onboarding_checklist::mark_logged_into_modrinth().await
    {
        tracing::warn!(
            "Failed to mark Blockium login in onboarding checklist: {error}"
        );
    }

    crate::state::set_blockium_remember(remember, &state.pool).await?;
    reconnect_friends(&state).await?;

    Ok(creds)
}

/// Lists the capes owned by the active Blockium website account, or an empty
/// list when the active account is a Mojang/Microsoft one.
#[tracing::instrument]
pub async fn get_blockium_capes() -> crate::Result<Vec<BlockiumSiteCape>> {
    let state = crate::State::get().await?;

    let Some(credentials) = ModrinthCredentials::get_active(&state.pool).await?
    else {
        return Ok(Vec::new());
    };

    if !credentials.is_blockium() {
        return Ok(Vec::new());
    }

    crate::state::fetch_blockium_site_capes(
        &credentials.session,
        &state.api_semaphore,
        &state.pool,
    )
    .await
}

/// Equips a website cape, or clears the equipped cape when `cape_id` is `None`.
#[tracing::instrument]
pub async fn set_blockium_cape(
    cape_id: Option<u32>,
) -> crate::Result<Vec<BlockiumSiteCape>> {
    let state = crate::State::get().await?;

    let Some(credentials) = ModrinthCredentials::get_active(&state.pool).await?
    else {
        bail!("tried to set a Blockium cape while signed out");
    };

    if !credentials.is_blockium() {
        bail!("tried to set a Blockium cape on a non-Blockium account");
    }

    crate::state::set_blockium_site_cape(
        &credentials.session,
        cape_id,
        &state.api_semaphore,
        &state.pool,
    )
    .await
}

/// Publishes the active Blockium account's worn skin, cape and wings to the
/// site. A no-op for Mojang/Microsoft accounts and when signed out, so the UI
/// can call it after every look change without handling errors.
#[tracing::instrument(skip(payload))]
pub async fn publish_blockium_cosmetics(
    payload: BlockiumCosmeticsPayload,
) -> crate::Result<()> {
    let state = crate::State::get().await?;

    let Some(credentials) = ModrinthCredentials::get_active(&state.pool).await?
    else {
        return Ok(());
    };

    if !credentials.is_blockium() {
        return Ok(());
    }

    crate::state::post_blockium_cosmetics(
        &credentials.session,
        &payload,
        &state.api_semaphore,
        &state.pool,
    )
    .await
}

/// Lists the players who published a look through the Blockium app.
#[tracing::instrument]
pub async fn get_blockium_players() -> crate::Result<Vec<BlockiumPlayer>> {
    let state = crate::State::get().await?;
    crate::state::fetch_blockium_players(&state.api_semaphore, &state.pool)
        .await
}

/// Returns a player's published skin texture as a `data:` URL.
#[tracing::instrument]
pub async fn get_blockium_player_skin(
    player_id: &str,
) -> crate::Result<String> {
    let state = crate::State::get().await?;
    crate::state::fetch_blockium_player_skin(
        player_id,
        &state.api_semaphore,
        &state.pool,
    )
    .await
}

#[tracing::instrument]
pub async fn logout() -> crate::Result<()> {
    let state = crate::State::get().await?;
    let was_signed_in = ModrinthCredentials::get_active(&state.pool)
        .await?
        .is_some();
    ModrinthCredentials::deactivate_all(&state.pool).await?;

    if was_signed_in {
        analytics::add_event(
            "Generic",
            AppEventType::ModrinthSignOut {
                is_refresh_failed: false,
            },
        );
    }

    state.presence.friends_socket.disconnect().await?;

    Ok(())
}

#[tracing::instrument]
pub async fn get_all() -> crate::Result<Vec<ModrinthCredentials>> {
    let state = crate::State::get().await?;
    ModrinthCredentials::get_all(&state.pool).await
}

#[tracing::instrument]
pub async fn set_active(user_id: &str) -> crate::Result<()> {
    let state = crate::State::get().await?;
    let users = ModrinthCredentials::get_all(&state.pool).await?;
    let Some(mut creds) =
        users.into_iter().find(|creds| creds.user_id == user_id)
    else {
        bail!("tried to activate nonexistent Blockium user with ID {user_id}");
    };

    creds.active = true;
    creds.upsert(&state.pool).await?;
    reconnect_friends(&state).await?;

    Ok(())
}

/// Removes a stored Modrinth account.
///
/// Set `initial_session_validation_failed` when the account is removed
/// because its stored session was invalid when the app started, so the
/// sign-out is recorded as a failed refresh.
#[tracing::instrument]
pub async fn remove_user(
    user_id: &str,
    initial_session_validation_failed: bool,
) -> crate::Result<()> {
    let state = crate::State::get().await?;
    let current = ModrinthCredentials::get_active(&state.pool).await?;
    ModrinthCredentials::remove(user_id, &state.pool).await?;

    if current.is_some_and(|creds| creds.user_id == user_id) {
        analytics::add_event(
            "Generic",
            AppEventType::ModrinthSignOut {
                is_refresh_failed: initial_session_validation_failed,
            },
        );
        state.presence.friends_socket.disconnect().await?;
    }

    Ok(())
}

/// Signs out of the active Blockium website account: revokes the session on
/// the website (best effort) and removes the stored launcher credentials, so
/// the launcher returns to the first-open account screen while Minecraft
/// instances and settings stay untouched.
#[tracing::instrument]
pub async fn blockium_sign_out() -> crate::Result<()> {
    let state = crate::State::get().await?;
    let current = ModrinthCredentials::get_active(&state.pool).await?;
    let Some(creds) = current else {
        return Ok(());
    };

    if is_blockium_user_id(&creds.user_id) {
        if let Err(error) = revoke_blockium_session(&creds.session).await {
            tracing::warn!("Blockium site session could not be revoked: {error}");
        }
    }

    remove_user(&creds.user_id, false).await
}

async fn reconnect_friends(state: &crate::State) -> crate::Result<()> {
    if let Err(error) = state.presence.friends_socket.disconnect().await {
        tracing::warn!("Failed to disconnect friends socket: {error}");
    }
    if let Err(error) = state
        .presence
        .friends_socket
        .connect(&state.pool, &state.api_semaphore, &state.process_manager)
        .await
    {
        tracing::warn!("Failed to reconnect friends socket: {error}");
    }

    Ok(())
}

#[tracing::instrument]
pub async fn get_credentials() -> crate::Result<Option<ModrinthCredentials>> {
    let state = crate::State::get().await?;
    let current =
        ModrinthCredentials::get_and_refresh(&state.pool, &state.api_semaphore)
            .await?;
    if current.is_none() {
        state.presence.friends_socket.disconnect().await?;
    }

    Ok(current)
}
