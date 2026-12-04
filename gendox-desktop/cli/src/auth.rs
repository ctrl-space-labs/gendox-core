use crate::{
    api::{check, Result},
    settings,
};
use base64::{engine::general_purpose::URL_SAFE_NO_PAD, Engine};
use reqwest::Client;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::{
    net::Ipv4Addr,
    path::Path,
    time::{Duration, SystemTime, UNIX_EPOCH},
};
use tokio::{
    io::{AsyncReadExt, AsyncWriteExt},
    net::TcpListener,
};
use url::{Host, Url};

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct ClientConfig {
    oidc_authority: Url,
    desktop_client_id: String,
}

#[derive(Deserialize)]
struct Discovery {
    authorization_endpoint: Url,
    token_endpoint: Url,
    device_authorization_endpoint: Option<Url>,
    revocation_endpoint: Option<Url>,
}

#[derive(Deserialize)]
struct DeviceCode {
    device_code: String,
    user_code: String,
    verification_uri: Url,
    verification_uri_complete: Option<Url>,
    expires_in: u64,
    #[serde(default = "default_interval")]
    interval: u64,
}

fn default_interval() -> u64 {
    5
}

/// How `gendox login` signs in.
#[derive(Clone, Copy, PartialEq)]
pub enum Method {
    /// The browser on this computer returns to a loopback address the CLI listens on.
    Browser { open: bool },
    /// A code entered on any device: for a server over SSH, with no browser of its own.
    Device,
}

/// Device codes where this computer has no browser to open: an SSH session, or Linux without a display.
pub fn default_method() -> Method {
    let ssh = std::env::var_os("SSH_CONNECTION").is_some() || std::env::var_os("SSH_TTY").is_some();
    let no_display = cfg!(target_os = "linux")
        && std::env::var_os("DISPLAY").is_none()
        && std::env::var_os("WAYLAND_DISPLAY").is_none();
    if ssh || no_display {
        Method::Device
    } else {
        Method::Browser { open: true }
    }
}

#[derive(Deserialize)]
struct Tokens {
    access_token: String,
    refresh_token: Option<String>,
    expires_in: u64,
}

#[derive(Deserialize, Serialize)]
struct Session {
    server: Url,
    token_endpoint: Url,
    client_id: String,
    access_token: String,
    refresh_token: Option<String>,
    expires_at: u64,
}

/// The server last signed in to, kept apart from the sign-in so that signing out does not forget it.
fn last_server_file(path: &Path) -> std::path::PathBuf {
    path.with_file_name("cli-server.json")
}

pub fn server(arg: Option<&str>, path: &Path) -> Result<Url> {
    let Some(arg) = arg else {
        return settings::load::<Session>(path)?
            .map(|session| session.server)
            .or(settings::load::<Url>(&last_server_file(path))?)
            .ok_or_else(|| {
                "Choose a server first, for example: gendox --server https://app.gendox.dev login"
                    .into()
            });
    };
    let mut url = Url::parse(arg)?;
    validate(&url)?;
    if url.query().is_some() || url.fragment().is_some() {
        return Err("The server address must not include a query or fragment".into());
    }
    let path = url.path().trim_end_matches('/');
    let api_path = if path.is_empty() {
        "/gendox/api/v1/".into()
    } else {
        format!("{path}/")
    };
    url.set_path(&api_path);
    Ok(url)
}

pub fn validate(url: &Url) -> Result<()> {
    let loopback = match url.host() {
        Some(Host::Domain("localhost")) => true,
        Some(Host::Ipv4(address)) => address.is_loopback(),
        Some(Host::Ipv6(address)) => address.is_loopback(),
        _ => false,
    };
    if url.host().is_none()
        || !url.username().is_empty()
        || url.password().is_some()
        || (url.scheme() != "https" && !(url.scheme() == "http" && loopback))
    {
        return Err("Use HTTPS, or HTTP on a loopback address for local development".into());
    }
    Ok(())
}

pub async fn token(client: &Client, server: &Url, path: &Path) -> Result<String> {
    if let Ok(token) = std::env::var("GENDOX_TOKEN") {
        return Ok(token);
    }
    let mut session = settings::load::<Session>(path)?
        .filter(|session| &session.server == server)
        .ok_or("Sign in with gendox login for this server")?;
    if session.expires_at <= now() + 60 {
        let refresh = session
            .refresh_token
            .as_deref()
            .ok_or("Session expired. Run gendox login again")?;
        let tokens = exchange(
            client,
            &session.token_endpoint,
            &[
                ("grant_type", "refresh_token"),
                ("client_id", &session.client_id),
                ("refresh_token", refresh),
            ],
        )
        .await?;
        session.update(tokens);
        settings::save(path, &session)?;
    }
    Ok(session.access_token)
}

/// The server's sign-in configuration and its issuer's endpoints, each checked to belong to the issuer.
async fn discover(client: &Client, server: &Url) -> Result<(ClientConfig, Discovery)> {
    let config: ClientConfig = check(
        client
            .get(server.join("public/client-config")?)
            .send()
            .await?,
    )
    .await?
    .json()
    .await?;
    validate(&config.oidc_authority)?;
    let endpoint = format!(
        "{}/.well-known/openid-configuration",
        config.oidc_authority.as_str().trim_end_matches('/')
    );
    let discovery: Discovery = check(client.get(endpoint).send().await?)
        .await?
        .json()
        .await?;
    for endpoint in [&discovery.authorization_endpoint, &discovery.token_endpoint]
        .into_iter()
        .chain(discovery.device_authorization_endpoint.as_ref())
        .chain(discovery.revocation_endpoint.as_ref())
    {
        validate(endpoint)?;
        if endpoint.origin() != config.oidc_authority.origin() {
            return Err("OIDC endpoints must belong to the configured issuer".into());
        }
    }
    Ok((config, discovery))
}

pub async fn login(
    client: &Client,
    server: Url,
    path: &Path,
    method: Method,
    callback_port: Option<u16>,
) -> Result<()> {
    let (config, discovery) = discover(client, &server).await?;
    let tokens = match method {
        Method::Device => device(client, &discovery, &config).await?,
        Method::Browser { open } => {
            browser(client, &discovery, &config, open, callback_port).await?
        }
    };
    let session = Session {
        server,
        token_endpoint: discovery.token_endpoint,
        client_id: config.desktop_client_id,
        expires_at: now() + tokens.expires_in,
        access_token: tokens.access_token,
        refresh_token: tokens.refresh_token,
    };
    settings::save(path, &session)?;
    settings::save(&last_server_file(path), &session.server)?;
    Ok(())
}

/// Ends the CLI's session: its refresh token is revoked at the issuer (RFC 7009), which ends the
/// session there too, and the saved sign-in is removed. The browser's own sign-in is not touched.
/// Returns the server that was signed out, or None when nothing was saved.
pub async fn logout(client: &Client, path: &Path) -> Result<Option<(Url, bool)>> {
    let Some(session) = settings::load::<Session>(path)? else {
        return Ok(None);
    };
    let revoked = revoke(client, &session).await.unwrap_or(false);
    match std::fs::remove_file(path) {
        Ok(()) => {}
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => {}
        Err(error) => return Err(error.into()),
    }
    Ok(Some((session.server, revoked)))
}

async fn revoke(client: &Client, session: &Session) -> Result<bool> {
    let Some(token) = session.refresh_token.as_deref() else {
        return Ok(false);
    };
    let (_, discovery) = discover(client, &session.server).await?;
    let Some(endpoint) = discovery.revocation_endpoint else {
        return Ok(false);
    };
    let response = client
        .post(endpoint)
        .form(&[
            ("client_id", session.client_id.as_str()),
            ("token", token),
            ("token_type_hint", "refresh_token"),
        ])
        .send()
        .await?;
    Ok(response.status().is_success())
}

/// The OAuth device authorization grant (RFC 8628), with PKCE: the user enters a short code at the
/// issuer's own page on any device while the CLI polls for the tokens.
async fn device(client: &Client, discovery: &Discovery, config: &ClientConfig) -> Result<Tokens> {
    let endpoint = discovery.device_authorization_endpoint.as_ref().ok_or(
        "This server's sign-in has no device codes. Use gendox login --no-browser with SSH port forwarding",
    )?;
    let verifier = secret()?;
    let challenge = URL_SAFE_NO_PAD.encode(Sha256::digest(verifier.as_bytes()));
    let response = client
        .post(endpoint.clone())
        .form(&[
            ("client_id", config.desktop_client_id.as_str()),
            ("scope", "openid profile email"),
            ("code_challenge", &challenge),
            ("code_challenge_method", "S256"),
        ])
        .send()
        .await?;
    if !response.status().is_success() {
        let error = oauth_error(response).await;
        return Err(if error == "unauthorized_client" {
            "This server does not allow signing in with a device code. Use gendox login --no-browser with SSH port forwarding, or GENDOX_TOKEN".into()
        } else {
            format!("Cannot start the device sign-in: {error}").into()
        });
    }
    let code: DeviceCode = response.json().await?;
    // The page the user is sent to must be the issuer's own: a code entered elsewhere signs someone else in.
    for page in
        std::iter::once(&code.verification_uri).chain(code.verification_uri_complete.as_ref())
    {
        validate(page)?;
        if page.origin() != config.oidc_authority.origin() {
            return Err("The sign-in page must belong to the configured issuer".into());
        }
    }
    eprintln!(
        "To sign in, open {} on any device and enter the code {}",
        code.verification_uri, code.user_code
    );
    if let Some(complete) = &code.verification_uri_complete {
        eprintln!("Or open {complete}");
    }
    eprintln!("Waiting for the sign-in…");
    let deadline = now() + code.expires_in.min(1800);
    let mut interval = code.interval.clamp(1, 60);
    loop {
        tokio::time::sleep(Duration::from_secs(interval)).await;
        if now() >= deadline {
            return Err("The code expired. Run gendox login again".into());
        }
        let response = client
            .post(discovery.token_endpoint.clone())
            .form(&[
                ("grant_type", "urn:ietf:params:oauth:grant-type:device_code"),
                ("client_id", config.desktop_client_id.as_str()),
                ("device_code", &code.device_code),
                ("code_verifier", &verifier),
            ])
            .send()
            .await?;
        if response.status().is_success() {
            return Ok(response.json().await?);
        }
        match oauth_error(response).await.as_str() {
            "authorization_pending" => {}
            "slow_down" => interval += 5,
            "access_denied" => return Err("The sign-in was declined".into()),
            "expired_token" => return Err("The code expired. Run gendox login again".into()),
            error => return Err(format!("Sign-in failed: {error}").into()),
        }
    }
}

async fn oauth_error(response: reqwest::Response) -> String {
    let status = response.status();
    response
        .json::<serde_json::Value>()
        .await
        .ok()
        .and_then(|body| body["error"].as_str().map(str::to_owned))
        .unwrap_or_else(|| status.to_string())
}

async fn browser(
    client: &Client,
    discovery: &Discovery,
    config: &ClientConfig,
    open_browser: bool,
    callback_port: Option<u16>,
) -> Result<Tokens> {
    let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, callback_port.unwrap_or(0))).await?;
    let redirect = format!(
        "http://127.0.0.1:{}/callback",
        listener.local_addr()?.port()
    );
    let state = secret()?;
    let verifier = secret()?;
    let challenge = URL_SAFE_NO_PAD.encode(Sha256::digest(verifier.as_bytes()));
    let mut authorize = discovery.authorization_endpoint.clone();
    authorize.query_pairs_mut().extend_pairs([
        ("client_id", config.desktop_client_id.as_str()),
        ("redirect_uri", &redirect),
        ("response_type", "code"),
        ("scope", "openid profile email"),
        ("state", &state),
        ("code_challenge", &challenge),
        ("code_challenge_method", "S256"),
    ]);
    eprintln!("Open this address in your browser to sign in:\n{authorize}");
    if open_browser {
        let _ = open::that_detached(authorize.as_str());
    }
    let code = tokio::time::timeout(Duration::from_secs(300), callback(listener, &state)).await??;
    exchange(
        client,
        &discovery.token_endpoint,
        &[
            ("grant_type", "authorization_code"),
            ("client_id", &config.desktop_client_id),
            ("redirect_uri", &redirect),
            ("code", &code),
            ("code_verifier", &verifier),
        ],
    )
    .await
}

async fn callback(listener: TcpListener, state: &str) -> Result<String> {
    loop {
        let (mut socket, _) = listener.accept().await?;
        let read = async {
            let mut bytes = Vec::new();
            while bytes.len() < 8192 {
                let byte = socket.read_u8().await?;
                bytes.push(byte);
                if bytes.ends_with(b"\r\n\r\n") {
                    break;
                }
            }
            Ok::<_, std::io::Error>(bytes)
        };
        let Ok(Ok(bytes)) = tokio::time::timeout(Duration::from_secs(3), read).await else {
            continue;
        };
        let request = String::from_utf8_lossy(&bytes);
        let Some(path) = request
            .lines()
            .next()
            .and_then(|line| line.strip_prefix("GET "))
            .and_then(|line| line.split_once(' '))
            .map(|(path, _)| path)
        else {
            continue;
        };
        let Ok(uri) = Url::parse(&format!("http://127.0.0.1{path}")) else {
            continue;
        };
        if uri.path() != "/callback"
            || !uri
                .query_pairs()
                .any(|(key, value)| key == "state" && value == state)
        {
            let _ = socket
                .write_all(
                    b"HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\nConnection: close\r\n\r\n",
                )
                .await;
            continue;
        }
        let code = uri
            .query_pairs()
            .find(|(key, _)| key == "code")
            .map(|(_, value)| value.into_owned());
        let message = if code.is_some() {
            "Return to Gendox in your terminal."
        } else {
            "Gendox sign-in was cancelled."
        };
        let _ = socket.write_all(format!("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{message}", message.len()).as_bytes()).await;
        return code.ok_or_else(|| "Sign-in was cancelled".into());
    }
}

async fn exchange(client: &Client, endpoint: &Url, fields: &[(&str, &str)]) -> Result<Tokens> {
    validate(endpoint)?;
    Ok(
        check(client.post(endpoint.clone()).form(fields).send().await?)
            .await?
            .json()
            .await?,
    )
}

impl Session {
    fn update(&mut self, tokens: Tokens) {
        self.access_token = tokens.access_token;
        self.expires_at = now() + tokens.expires_in;
        if tokens.refresh_token.is_some() {
            self.refresh_token = tokens.refresh_token;
        }
    }
}

fn now() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default()
        .as_secs()
}

fn secret() -> Result<String> {
    let mut bytes = [0; 32];
    getrandom::fill(&mut bytes).map_err(|_| "Cannot generate secure login state")?;
    Ok(URL_SAFE_NO_PAD.encode(bytes))
}
