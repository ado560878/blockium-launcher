use crate::api::Result;
use crate::api::oauth_utils;
use crate::api::oauth_utils::auth_code_reply::AuthReplySession;
use crate::api::oauth_utils::auth_seal::AuthSeal;
use anyhow::Context;
use std::time::Instant;
use tauri::Manager;
use tauri::Runtime;
use tauri::plugin::TauriPlugin;
use tauri_plugin_opener::OpenerExt;
use theseus::ErrorKind;
use theseus::analytics::{self, AppEventType, ModrinthSignInFailureReason};
use theseus::prelude::*;
use url::Url;

const LAUNCHER_AUTH_PROTOCOL: &str = "2";

const BLOCKIUM_SESSION_COOKIE: &str = "blockium_session";
/// Older/alternative name the Blockium site also accepts for the same session.
const BLOCKIUM_SESSION_FALLBACK_COOKIE: &str = "bk_session";
const BLOCKIUM_LOGIN_TIMEOUT_SECONDS: u64 = 300;

fn is_session_cookie_name(name: &str) -> bool {
    name == BLOCKIUM_SESSION_COOKIE || name == BLOCKIUM_SESSION_FALLBACK_COOKIE
}

pub fn init<R: tauri::Runtime>() -> TauriPlugin<R> {
    tauri::plugin::Builder::new("mr-auth")
        .invoke_handler(tauri::generate_handler![
            modrinth_login,
            blockium_site_login,
            blockium_password_login,
            blockium_logout,
            blockium_site_origin,
            blockium_profile,
            blockium_capes,
            set_blockium_cape,
            blockium_publish_cosmetics,
            blockium_players,
            blockium_player_skin,
            logout,
            get,
            get_all,
            set_active,
            remove_account,
            cancel_modrinth_login,
        ])
        .build()
}

#[tauri::command]
pub async fn modrinth_login<R: Runtime>(
    app: tauri::AppHandle<R>,
    flow: mr_auth::ModrinthAuthFlow,
    add_account: Option<bool>,
) -> Result<ModrinthCredentials> {
    let started_at = Instant::now();
    let result = sign_in(&app, flow, add_account.unwrap_or(false)).await;
    let duration_ms = analytics::elapsed_ms(started_at);

    match result {
        Ok(credentials) => {
            analytics::add_event(
                "Generic",
                AppEventType::ModrinthSignIn { duration_ms },
            );
            Ok(credentials)
        }
        Err((reason, error)) => {
            analytics::add_event(
                "Generic",
                AppEventType::ModrinthSignInFailed {
                    reason,
                    duration_ms,
                },
            );
            Err(error.into())
        }
    }
}

async fn sign_in<R: Runtime>(
    app: &tauri::AppHandle<R>,
    flow: mr_auth::ModrinthAuthFlow,
    add_account: bool,
) -> std::result::Result<
    ModrinthCredentials,
    (ModrinthSignInFailureReason, theseus::Error),
> {
    let seal = AuthSeal::generate();
    let mut reply = AuthReplySession::start(seal.nonce().to_string());
    let auth_code_recv_socket = reply.socket_addr().await.map_err(|error| {
        (ModrinthSignInFailureReason::ReplyListenerFailed, error)
    })?;
    let begin_url = mr_auth::authenticate_begin_flow(flow)
        .await
        .map_err(|error| (ModrinthSignInFailureReason::Other, error))?;
    let public_key = seal
        .public_key()
        .map_err(|error| (ModrinthSignInFailureReason::Other, error))?;
    let auth_request_uri = auth_request_url(
        begin_url,
        &auth_code_recv_socket,
        &public_key,
        seal.nonce(),
        add_account,
    )
    .map_err(|error| (ModrinthSignInFailureReason::Other, error))?;

    app.opener()
        .open_url(auth_request_uri, None::<&str>)
        .context("failed to open auth request URI")
        .map_err(|error| {
            (ModrinthSignInFailureReason::BrowserOpenFailed, error)
        })?;

    let auth_code = match reply.wait().await {
        Ok(Some(auth_code)) => auth_code,
        Ok(None) => {
            return Err((
                ModrinthSignInFailureReason::Cancelled,
                ErrorKind::LoginCanceled.into(),
            ));
        }
        Err(error) => {
            return Err((
                ModrinthSignInFailureReason::ReplyListenerFailed,
                error,
            ));
        }
    };
    let session_token = seal
        .open(&auth_code)
        .map_err(|error| (ModrinthSignInFailureReason::InvalidReply, error))?;

    #[rustfmt::skip] // rustfmt makes this look weird
    let credentials = mr_auth::authenticate_finish_flow(&session_token)
        .await
        .map_err(|error| {
            let reason = match theseus::error_code(&error) {
                "network_error" | "api_error" | "parse_error" => {
                    ModrinthSignInFailureReason::FetchUserFailed
                }
                _ => ModrinthSignInFailureReason::Other,
            };
            (reason, error)
        })?;

    if let Some(main_window) = app.get_window("main") {
        main_window.set_focus().ok();
    }

    Ok(credentials)
}

#[tauri::command]
pub async fn logout() -> Result<()> {
    Ok(theseus::mr_auth::logout().await?)
}

/// Opens the Blockium website sign-in in an embedded window and completes the
/// launcher sign-in once the site issues its session cookie.
#[tauri::command]
pub async fn blockium_site_login<R: Runtime>(
    app: tauri::AppHandle<R>,
    remember: Option<bool>,
) -> Result<Option<ModrinthCredentials>> {
    if let Some(window) = app.get_webview_window("blockium-signin") {
        window.close()?;
    }

    let login_url = mr_auth::get_blockium_account_url()
        .parse()
        .context("error parsing Blockium sign-in URL")?;
    let site_origin: url::Url = mr_auth::blockium_site_origin()
        .parse()
        .context("error parsing Blockium site origin")?;
    let site_host = site_origin.host_str().unwrap_or_default().to_string();

    // A session cookie left over from an earlier sign-in (or from a session
    // that is no longer valid) would be read on the very first poll and the
    // window would close before Discord even loads. Snapshot and delete those
    // values first, and never accept them as a fresh login. The site issues
    // both `blockium_session` and `bk_session`, so both names are covered.
    let mut stale_tokens: std::collections::HashSet<String> =
        std::collections::HashSet::new();
    if let Some(main) = app.get_webview_window("main") {
        match main.cookies() {
            Ok(cookies) => {
                for cookie in cookies {
                    if is_session_cookie_name(cookie.name())
                        && cookie_matches_host(cookie.domain(), &site_host)
                    {
                        stale_tokens.insert(cookie.value().to_string());
                        if let Err(error) = main.delete_cookie(cookie) {
                            tracing::warn!(
                                "blockium sign-in: stale cookie delete failed: {error:?}"
                            );
                        }
                    }
                }
            }
            Err(error) => tracing::warn!(
                "blockium sign-in: could not read main cookies: {error:?}"
            ),
        }
    }
    tracing::warn!(
        "blockium sign-in: cleared {} stale site cookie(s)",
        stale_tokens.len()
    );

    let window = tauri::WebviewWindowBuilder::new(
        &app,
        "blockium-signin",
        tauri::WebviewUrl::External(login_url),
    )
    .title("Blockium - Hesap")
    .inner_size(560.0, 760.0)
    .min_inner_size(420.0, 620.0)
    .focused(true)
    .center()
    .build()?;
    let _ = window.set_focus();

    // The new window may share its WebView2 profile (and therefore its cookie
    // jar) with the main window; snapshot and clear any remaining site session
    // cookie here as well so it cannot be mistaken for a freshly issued one.
    match window.cookies() {
        Ok(cookies) => {
            for cookie in cookies {
                if is_session_cookie_name(cookie.name())
                    && cookie_matches_host(cookie.domain(), &site_host)
                {
                    stale_tokens.insert(cookie.value().to_string());
                    if let Err(error) = window.delete_cookie(cookie) {
                        tracing::warn!(
                            "blockium sign-in: stale cookie delete failed: {error:?}"
                        );
                    }
                }
            }
        }
        Err(error) => tracing::warn!(
            "blockium sign-in: could not snapshot window cookies: {error:?}"
        ),
    }
    tracing::warn!(
        "blockium sign-in: ignoring {} stale site cookie(s)",
        stale_tokens.len()
    );

    // Track the window lifecycle explicitly: `get_webview_window` only reflects
    // the manager map and must not be the sole signal that the user closed the
    // window while cookie reads are still settling.
    let closed = std::sync::Arc::new(std::sync::atomic::AtomicBool::new(false));
    {
        let closed = closed.clone();
        window.on_window_event(move |event| match event {
            tauri::WindowEvent::CloseRequested { .. }
            | tauri::WindowEvent::Destroyed => {
                tracing::warn!("blockium-signin event: {event:?}");
                closed.store(true, std::sync::atomic::Ordering::SeqCst);
            }
            _ => {}
        });
    }
    tracing::warn!(
        "blockium sign-in window built: label={} lookup={} title_ok={} closed={}",
        window.label(),
        app.get_webview_window("blockium-signin").is_some(),
        window.title().is_ok(),
        closed.load(std::sync::atomic::Ordering::SeqCst),
    );

    let deadline = std::time::Instant::now()
        + std::time::Duration::from_secs(BLOCKIUM_LOGIN_TIMEOUT_SECONDS);

    // Cookies are set by the site's OAuth callback, which redirects back to the
    // site root, so reading the jar is enough once the flow finishes. Polling
    // also covers the case where the redirect happens between two ticks.
    let mut session_token: Option<String> = None;
    let mut cookie_error_since: Option<std::time::Instant> = None;
    let mut missing_since: Option<std::time::Instant> = None;
    let started = std::time::Instant::now();
    let mut iteration: u32 = 0;
    while std::time::Instant::now() < deadline {
        iteration += 1;
        let lookup = app.get_webview_window("blockium-signin").is_some();
        let closed_flag = closed.load(std::sync::atomic::Ordering::SeqCst);
        match read_blockium_session(&window, &site_origin) {
            Ok(Some(token)) if stale_tokens.contains(&token) => {
                cookie_error_since = None;
                missing_since = None;
                if iteration <= 3 || iteration % 20 == 0 {
                    tracing::warn!(
                        "blockium sign-in: ignoring stale session cookie after {:?} (iter {iteration})",
                        started.elapsed()
                    );
                }
            }
            Ok(Some(token)) => {
                tracing::warn!(
                    "blockium sign-in: session cookie found after {:?} (iter {iteration})",
                    started.elapsed()
                );
                session_token = Some(token);
                break;
            }
            Ok(None) => {
                cookie_error_since = None;
                missing_since = None;
                if iteration <= 3 || iteration % 20 == 0 {
                    tracing::warn!(
                        "blockium sign-in: waiting for cookie after {:?} (iter {iteration}, lookup={lookup}, closed={closed_flag})",
                        started.elapsed()
                    );
                }
            }
            Err(error) => {
                tracing::warn!(
                    "blockium sign-in: cookie read failed after {:?} (iter {iteration}, lookup={lookup}, closed={closed_flag}, title_ok={}): {error:?}",
                    started.elapsed(),
                    window.title().is_ok(),
                );
                if closed_flag {
                    tracing::warn!("blockium sign-in: stopping, window closed");
                    break;
                }
                if !lookup {
                    let since = *missing_since
                        .get_or_insert_with(std::time::Instant::now);
                    if since.elapsed() > std::time::Duration::from_secs(5) {
                        tracing::warn!(
                            "blockium sign-in: stopping, window missing for 5s"
                        );
                        break;
                    }
                } else {
                    missing_since = None;
                }
                let since = *cookie_error_since
                    .get_or_insert_with(std::time::Instant::now);
                if since.elapsed() > std::time::Duration::from_secs(10) {
                    tracing::warn!(
                        "Blockium sign-in cookies could not be read: {error:?}"
                    );
                    break;
                }
            }
        }

        tokio::time::sleep(std::time::Duration::from_millis(300)).await;
    }
    tracing::warn!(
        "blockium sign-in loop ended after {:?} (iter {iteration}, token={})",
        started.elapsed(),
        session_token.is_some()
    );

    let _ = window.close();

    let Some(session_token) = session_token else {
        return Ok(None);
    };

    let credentials =
        theseus::mr_auth::authenticate_finish_blockium_flow(
            &session_token,
            remember.unwrap_or(true),
        )
        .await?;
    if let Some(main_window) = app.get_window("main") {
        main_window.set_focus().ok();
    }

    let Some(credentials) = credentials else {
        return Err(anyhow::anyhow!(
            "Blockium oturumu doğrulanamadı. Lütfen tekrar dene."
        )
        .into());
    };

    Ok(Some(credentials))
}

/// Signs in with a Blockium website username and password. The site session
/// token returned by `POST /api/auth/login` is validated through `/api/me`
/// before it becomes the active launcher account.
#[tauri::command]
pub async fn blockium_password_login(
    username: String,
    password: String,
    remember: Option<bool>,
) -> Result<Option<ModrinthCredentials>> {
    let credentials = theseus::mr_auth::authenticate_blockium_password_flow(
        false,
        &username,
        &password,
        None,
        remember.unwrap_or(true),
    )
    .await?;
    Ok(Some(credentials))
}

/// Signs out of the active Blockium account: revokes the site session and
/// removes the stored launcher credentials. Instances and settings are kept.
#[tauri::command]
pub async fn blockium_logout() -> Result<()> {
    Ok(theseus::mr_auth::blockium_sign_out().await?)
}

/// Site origin the launcher talks to (`BLOCKIUM_SITE_URL` when set, otherwise
/// the compiled production domain), so the frontend opens the same site for
/// "Siteye Git" and reads the server list from the same place.
#[tauri::command]
pub fn blockium_site_origin() -> String {
    theseus::mr_auth::blockium_site_origin().to_string()
}

/// Reads the Blockium session cookie from the webview's cookie jar.
///
/// Uses `cookies()` rather than `cookies_for_url()`: the latter unwraps its
/// channel in Tauri's runtime and aborts the process when the webview has
/// already been destroyed, while `cookies()` reports a closed webview as an
/// ordinary error.
fn read_blockium_session<R: Runtime>(
    window: &tauri::WebviewWindow<R>,
    site_origin: &url::Url,
) -> Result<Option<String>> {
    let site_host = site_origin.host_str().unwrap_or_default();
    let cookies = window.cookies()?;

    let mut site_cookies: Vec<_> = cookies
        .into_iter()
        .filter(|cookie| cookie_matches_host(cookie.domain(), site_host))
        .collect();
    // Prefer the primary cookie name, but accept the fallback name the site
    // also sets so a login is detected whichever one survived.
    let preferred = site_cookies
        .iter()
        .position(|cookie| cookie.name() == BLOCKIUM_SESSION_COOKIE)
        .or_else(|| {
            site_cookies
                .iter()
                .position(|cookie| cookie.name() == BLOCKIUM_SESSION_FALLBACK_COOKIE)
        });
    Ok(preferred
        .map(|index| site_cookies.swap_remove(index).value().to_string())
        .filter(|value| !value.is_empty()))
}

/// Whether a cookie's domain applies to the Blockium site host. Cookies without
/// a reported domain come from the sign-in webview itself and are accepted.
fn cookie_matches_host(domain: Option<&str>, host: &str) -> bool {
    let Some(domain) = domain else {
        return true;
    };
    if host.is_empty() {
        return true;
    }

    let domain = domain.trim_start_matches('.');
    host == domain || host.ends_with(&format!(".{domain}"))
}

/// Returns the Blockium website profile for the active account, refreshed from
/// the site first so VIP status and other account changes show up immediately.
/// Falls back to the cached profile when the site is unreachable, and returns
/// `None` (after dropping the account) when the site rejected the session.
#[tauri::command]
pub async fn blockium_profile(
) -> Result<Option<theseus::mr_auth::BlockiumProfile>> {
    Ok(theseus::mr_auth::refresh_blockium_profile().await?)
}

/// `invoke('plugin:mr-auth|blockium_capes')`
///
/// Returns the capes owned by the Blockium website account. Empty for
/// Microsoft accounts, which use their own Mojang capes.
#[tauri::command]
pub async fn blockium_capes() -> Result<Vec<theseus::mr_auth::BlockiumSiteCape>>
{
    Ok(theseus::mr_auth::get_blockium_capes().await?)
}

/// `invoke('plugin:mr-auth|set_blockium_cape', { capeId })`
///
/// Equips a website cape, or clears it when `capeId` is `null`, then returns
/// the site's updated cape list.
#[tauri::command]
pub async fn set_blockium_cape(
    cape_id: Option<u32>,
) -> Result<Vec<theseus::mr_auth::BlockiumSiteCape>> {
    Ok(theseus::mr_auth::set_blockium_cape(cape_id).await?)
}

/// `invoke('plugin:mr-auth|blockium_publish_cosmetics', { payload })`
///
/// Publishes the worn skin, cape and wings to the Blockium site so other
/// players using the app see the same look.
#[tauri::command]
pub async fn blockium_publish_cosmetics(
    payload: theseus::mr_auth::BlockiumCosmeticsPayload,
) -> Result<()> {
    Ok(theseus::mr_auth::publish_blockium_cosmetics(payload).await?)
}

/// `invoke('plugin:mr-auth|blockium_players')`
///
/// Lists players who use the Blockium app and their published looks.
#[tauri::command]
pub async fn blockium_players(
) -> Result<Vec<theseus::mr_auth::BlockiumPlayer>> {
    Ok(theseus::mr_auth::get_blockium_players().await?)
}

/// `invoke('plugin:mr-auth|blockium_player_skin', { playerId })`
///
/// Returns a player's published skin PNG as a `data:` URL.
#[tauri::command]
pub async fn blockium_player_skin(player_id: String) -> Result<String> {
    Ok(theseus::mr_auth::get_blockium_player_skin(&player_id).await?)
}

#[tauri::command]
pub async fn get() -> Result<Option<ModrinthCredentials>> {
    Ok(theseus::mr_auth::get_credentials().await?)
}

#[tauri::command]
pub async fn get_all() -> Result<Vec<ModrinthCredentials>> {
    Ok(theseus::mr_auth::get_all().await?)
}

#[tauri::command]
pub async fn set_active(user_id: String) -> Result<()> {
    Ok(theseus::mr_auth::set_active(&user_id).await?)
}

#[tauri::command]
pub async fn remove_account(
    user_id: String,
    initial_session_validation_failed: Option<bool>,
) -> Result<()> {
    Ok(theseus::mr_auth::remove_user(
        &user_id,
        initial_session_validation_failed.unwrap_or(false),
    )
    .await?)
}

#[tauri::command]
pub fn cancel_modrinth_login() {
    oauth_utils::auth_code_reply::cancel_pending_auth();
}

fn auth_request_url(
    begin_url: &str,
    socket: &std::net::SocketAddr,
    public_key: &str,
    nonce: &str,
    add_account: bool,
) -> theseus::Result<String> {
    let mut url =
        Url::parse(begin_url).context("failed to build auth request URI")?;
    {
        let mut query = url.query_pairs_mut();
        query.append_pair("launcher", "true");
        query.append_pair("protocol", LAUNCHER_AUTH_PROTOCOL);
        query.append_pair("key", public_key);
        query.append_pair("nonce", nonce);
        query.append_pair("ipver", if socket.is_ipv4() { "4" } else { "6" });
        query.append_pair("port", &socket.port().to_string());
        if add_account {
            query.append_pair("add_account", "true");
        }
    }

    Ok(url.into())
}
