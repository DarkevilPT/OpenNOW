//! Passwordless Microsoft sign-in for Xbox Cloud Gaming.
//!
//! The flow mirrors the GeForce NOW device sign-in OpenNOW already uses: the
//! core asks Xbox for a short code, the shell shows it with the verification
//! URL, and the core polls until the account holder approves it in their own
//! browser. No password or MFA secret ever reaches the app.
//!
//! The device code ticket is exchanged for an Xbox Live user token, which is
//! exchanged again for an XSTS token scoped to `http://xboxlive.com`. That
//! token authenticates profile reads today and cloud session calls later. Only
//! the refresh token is persisted.
use crate::gfn::ServiceError;
use reqwest::blocking::Client;
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

/// The public Xbox Live client id used by the Xbox apps for the
/// `MBI_SSL` ticket. It is a public client, so no secret is involved.
pub const CLIENT_ID: &str = "000000004C12AE6F";
pub const SCOPE: &str = "service::user.auth.xboxlive.com::MBI_SSL";
pub const VERIFICATION_URI: &str = "https://www.microsoft.com/link";

const DEVICE_CODE_PATH: &str = "/oauth20_connect.srf";
const TOKEN_PATH: &str = "/oauth20_token.srf";
const XSTS_PATH: &str = "/xsts/authorize";
const PROFILE_PATH: &str =
    "/users/me/profile/settings?settings=Gamertag%2CGamerscore%2CGameDisplayPicRaw%2CAccountTier";
const DEFAULT_INTERVAL: Duration = Duration::from_secs(5);
const MAXIMUM_INTERVAL: Duration = Duration::from_secs(30);
const DEVICE_CODE_LIFETIME: Duration = Duration::from_secs(15 * 60);

#[derive(Clone, Debug)]
pub struct Endpoints {
    pub login: String,
    pub xsts: String,
    pub profile: String,
}

impl Default for Endpoints {
    fn default() -> Self {
        Self {
            login: "https://login.live.com".into(),
            xsts: "https://xsts.auth.xboxlive.com".into(),
            profile: "https://profile.xboxlive.com".into(),
        }
    }
}

fn error(code: &'static str, message: impl Into<String>) -> ServiceError {
    ServiceError {
        code,
        message: message.into(),
    }
}

fn network(context: &str, failure: reqwest::Error) -> ServiceError {
    ServiceError::network(context, failure)
}

/// A device code waiting for approval.
#[derive(Clone, Debug)]
pub struct DeviceLogin {
    pub user_code: String,
    pub verification_uri: String,
    device_code: String,
    expires_at: Instant,
    pub interval: Duration,
    last_poll: Option<Instant>,
}

impl DeviceLogin {
    pub fn expires_in_seconds(&self) -> u64 {
        self.expires_at
            .saturating_duration_since(Instant::now())
            .as_secs()
    }

    pub fn public_view(&self) -> Value {
        json!({
            "userCode": self.user_code,
            "verificationUri": self.verification_uri,
            "expiresInSeconds": self.expires_in_seconds(),
            "intervalSeconds": self.interval.as_secs(),
        })
    }
}

pub enum PollOutcome {
    Pending { retry_after: Duration },
    SignedIn(Account),
}

/// The signed-in Xbox account. The refresh token is deliberately not part of
/// `Serialize`, so no protocol response can carry it by accident.
#[derive(Clone, Debug)]
pub struct Account {
    pub xuid: String,
    pub gamertag: String,
    pub gamerpic: String,
    pub gamerscore: String,
    pub account_tier: String,
    pub signed_in_at: u64,
    pub refresh_token: String,
    // Kept for the Xbox Live calls that follow sign-in; the profile read uses
    // them immediately, and cloud session calls will reuse them.
    #[allow(dead_code)]
    pub xsts_token: String,
    #[allow(dead_code)]
    pub user_hash: String,
    #[allow(dead_code)]
    pub xsts_expires_at: u64,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct StoredAccount {
    xuid: String,
    gamertag: String,
    #[serde(default)]
    gamerpic: String,
    #[serde(default)]
    gamerscore: String,
    #[serde(default)]
    account_tier: String,
    #[serde(default)]
    signed_in_at: u64,
    refresh_token: String,
}

impl Account {
    pub fn public_view(&self) -> Value {
        json!({
            "signedIn": true,
            "userId": self.xuid,
            "gamertag": self.gamertag,
            "gamerpic": self.gamerpic,
            "gamerscore": self.gamerscore,
            "accountTier": self.account_tier,
            "signedInAt": self.signed_in_at,
        })
    }

    pub fn stored(&self) -> Value {
        serde_json::to_value(StoredAccount {
            xuid: self.xuid.clone(),
            gamertag: self.gamertag.clone(),
            gamerpic: self.gamerpic.clone(),
            gamerscore: self.gamerscore.clone(),
            account_tier: self.account_tier.clone(),
            signed_in_at: self.signed_in_at,
            refresh_token: self.refresh_token.clone(),
        })
        .unwrap_or_else(|_| json!({}))
    }
}

fn now_epoch() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|elapsed| elapsed.as_secs())
        .unwrap_or_default()
}

/// Starts a device sign-in. The returned login must be shown to the user; the
/// verification URL is fixed by Microsoft and is never taken from the response.
pub fn start(client: &Client, endpoints: &Endpoints) -> Result<DeviceLogin, ServiceError> {
    crate::requests::check()?;
    let response = client
        .post(format!(
            "{}{}",
            endpoints.login.trim_end_matches('/'),
            DEVICE_CODE_PATH
        ))
        .header("Accept", "application/json")
        .form(&[
            ("client_id", CLIENT_ID),
            ("scope", SCOPE),
            ("response_type", "device_code"),
            ("response_mode", "query"),
        ])
        .timeout(Duration::from_secs(20))
        .send()
        .map_err(|failure| network("Could not reach Microsoft sign-in", failure))?;
    let status = response.status();
    let body = response
        .text()
        .map_err(|failure| network("Could not read the Microsoft sign-in answer", failure))?;
    if !status.is_success() {
        return Err(error(
            "xbox_sign_in_unavailable",
            format!("Microsoft sign-in answered {status}"),
        ));
    }
    let value: Value = serde_json::from_str(&body).map_err(|_| {
        error(
            "xbox_sign_in_unavailable",
            "Microsoft sign-in answered with invalid JSON",
        )
    })?;
    parse_device_code(&value)
}

pub fn parse_device_code(value: &Value) -> Result<DeviceLogin, ServiceError> {
    let user_code = value
        .get("user_code")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|code| !code.is_empty() && code.len() <= 32)
        .ok_or_else(|| {
            error(
                "xbox_sign_in_unavailable",
                "Microsoft sign-in omitted the user code",
            )
        })?;
    let device_code = value
        .get("device_code")
        .and_then(Value::as_str)
        .filter(|code| !code.is_empty())
        .ok_or_else(|| {
            error(
                "xbox_sign_in_unavailable",
                "Microsoft sign-in omitted the device code",
            )
        })?;
    let interval = value
        .get("interval")
        .and_then(Value::as_u64)
        .map(|seconds| Duration::from_secs(seconds.clamp(1, 30)))
        .unwrap_or(DEFAULT_INTERVAL);
    let lifetime = value
        .get("expires_in")
        .and_then(Value::as_u64)
        .map(|seconds| Duration::from_secs(seconds.min(3600)))
        .unwrap_or(DEVICE_CODE_LIFETIME);
    Ok(DeviceLogin {
        user_code: user_code.to_owned(),
        verification_uri: VERIFICATION_URI.to_owned(),
        device_code: device_code.to_owned(),
        expires_at: Instant::now() + lifetime,
        interval,
        last_poll: None,
    })
}

/// Polls once. The core owns the pacing: callers that poll faster than the
/// issued interval get a `pending` answer without a network request.
pub fn poll(
    client: &Client,
    endpoints: &Endpoints,
    login: &mut DeviceLogin,
) -> Result<PollOutcome, ServiceError> {
    if Instant::now() >= login.expires_at {
        return Err(error(
            "xbox_sign_in_expired",
            "The Microsoft sign-in code expired. Start sign-in again.",
        ));
    }
    if let Some(last) = login.last_poll
        && last.elapsed() < login.interval
    {
        return Ok(PollOutcome::Pending {
            retry_after: login.interval.saturating_sub(last.elapsed()),
        });
    }
    login.last_poll = Some(Instant::now());
    crate::requests::check()?;
    let response = client
        .post(format!(
            "{}{}",
            endpoints.login.trim_end_matches('/'),
            TOKEN_PATH
        ))
        .header("Accept", "application/json")
        .form(&[
            ("client_id", CLIENT_ID),
            ("device_code", login.device_code.as_str()),
            ("grant_type", "urn:ietf:params:oauth:grant-type:device_code"),
        ])
        .timeout(Duration::from_secs(20))
        .send()
        .map_err(|failure| network("Could not reach Microsoft sign-in", failure))?;
    let body = response
        .text()
        .map_err(|failure| network("Could not read the Microsoft sign-in answer", failure))?;
    let value: Value = serde_json::from_str(&body).map_err(|_| {
        error(
            "xbox_sign_in_failed",
            "Microsoft sign-in answered with invalid JSON",
        )
    })?;
    if let Some(access_token) = value.get("access_token").and_then(Value::as_str) {
        let refresh_token = value
            .get("refresh_token")
            .and_then(Value::as_str)
            .filter(|token| !token.is_empty())
            .ok_or_else(|| {
                error(
                    "xbox_sign_in_failed",
                    "Microsoft sign-in did not return a refresh token",
                )
            })?;
        let account = complete(client, endpoints, access_token, refresh_token)?;
        return Ok(PollOutcome::SignedIn(account));
    }
    match value.get("error").and_then(Value::as_str) {
        Some("authorization_pending") => Ok(PollOutcome::Pending {
            retry_after: login.interval,
        }),
        Some("slow_down") => {
            login.interval = (login.interval + Duration::from_secs(5)).min(MAXIMUM_INTERVAL);
            Ok(PollOutcome::Pending {
                retry_after: login.interval,
            })
        }
        Some("expired_token") | Some("code_expired") => Err(error(
            "xbox_sign_in_expired",
            "The Microsoft sign-in code expired. Start sign-in again.",
        )),
        Some("authorization_declined") => Err(error(
            "xbox_sign_in_declined",
            "The Microsoft sign-in was declined on the account page.",
        )),
        Some("bad_verification_code") => Err(error(
            "xbox_sign_in_failed",
            "Microsoft rejected the sign-in code. Start sign-in again.",
        )),
        Some(other) if other.len() <= 64 => Err(error(
            "xbox_sign_in_failed",
            format!("Microsoft sign-in failed ({other})"),
        )),
        _ => Err(error(
            "xbox_sign_in_failed",
            "Microsoft sign-in returned an unexpected answer",
        )),
    }
}

/// Exchanges a user token for XSTS and reads the profile.
pub fn complete(
    client: &Client,
    endpoints: &Endpoints,
    user_token: &str,
    refresh_token: &str,
) -> Result<Account, ServiceError> {
    let (xsts_token, user_hash, xsts_expires_at) = authorize(client, endpoints, user_token)?;
    let profile = read_profile(client, endpoints, &xsts_token, &user_hash).unwrap_or_default();
    Ok(Account {
        xuid: profile.xuid.unwrap_or_else(|| user_hash.clone()),
        gamertag: profile.gamertag.unwrap_or_default(),
        gamerpic: profile.gamerpic.unwrap_or_default(),
        gamerscore: profile.gamerscore.unwrap_or_default(),
        account_tier: profile.account_tier.unwrap_or_default(),
        signed_in_at: now_epoch(),
        refresh_token: refresh_token.to_owned(),
        xsts_token,
        user_hash,
        xsts_expires_at,
    })
}

/// Re-signs in from a stored refresh token. Used at launch and when the XSTS
/// token goes stale; a revoked token surfaces as `xbox_sign_in_expired`.
pub fn refresh(
    client: &Client,
    endpoints: &Endpoints,
    refresh_token: &str,
) -> Result<Account, ServiceError> {
    crate::requests::check()?;
    let response = client
        .post(format!(
            "{}{}",
            endpoints.login.trim_end_matches('/'),
            TOKEN_PATH
        ))
        .header("Accept", "application/json")
        .form(&[
            ("client_id", CLIENT_ID),
            ("refresh_token", refresh_token),
            ("grant_type", "refresh_token"),
            ("scope", SCOPE),
        ])
        .timeout(Duration::from_secs(20))
        .send()
        .map_err(|failure| network("Could not reach Microsoft sign-in", failure))?;
    let body = response
        .text()
        .map_err(|failure| network("Could not read the Microsoft sign-in answer", failure))?;
    let value: Value = serde_json::from_str(&body).map_err(|_| {
        error(
            "xbox_sign_in_failed",
            "Microsoft sign-in answered with invalid JSON",
        )
    })?;
    let Some(access_token) = value.get("access_token").and_then(Value::as_str) else {
        return Err(error(
            "xbox_sign_in_expired",
            "The saved Xbox account needs to sign in again.",
        ));
    };
    let next_refresh = value
        .get("refresh_token")
        .and_then(Value::as_str)
        .filter(|token| !token.is_empty())
        .unwrap_or(refresh_token);
    complete(client, endpoints, access_token, next_refresh)
}

fn authorize(
    client: &Client,
    endpoints: &Endpoints,
    user_token: &str,
) -> Result<(String, String, u64), ServiceError> {
    crate::requests::check()?;
    let body = json!({
        "Properties": {"SandboxId": "RETAIL", "UserTokens": [user_token]},
        "RelyingParty": "http://xboxlive.com",
        "TokenType": "JWT",
        "AppId": CLIENT_ID,
    });
    let response = client
        .post(format!(
            "{}{}",
            endpoints.xsts.trim_end_matches('/'),
            XSTS_PATH
        ))
        .header("Accept", "application/json")
        .header("x-xbl-contract-version", "1")
        .json(&body)
        .timeout(Duration::from_secs(20))
        .send()
        .map_err(|failure| network("Could not reach Xbox Live", failure))?;
    let status = response.status();
    let text = response
        .text()
        .map_err(|failure| network("Could not read the Xbox Live answer", failure))?;
    let value: Value = serde_json::from_str(&text).map_err(|_| {
        error(
            "xbox_sign_in_failed",
            "Xbox Live answered with invalid JSON",
        )
    })?;
    if !status.is_success() {
        return Err(xsts_failure(&value));
    }
    let token = value
        .get("Token")
        .and_then(Value::as_str)
        .filter(|token| !token.is_empty())
        .ok_or_else(|| error("xbox_sign_in_failed", "Xbox Live did not return a token"))?;
    let user_hash = value
        .pointer("/DisplayClaims/xui/0/uhs")
        .and_then(Value::as_str)
        .filter(|hash| !hash.is_empty())
        .ok_or_else(|| {
            error(
                "xbox_sign_in_failed",
                "Xbox Live did not return a user hash",
            )
        })?;
    let expires_at = value
        .get("NotAfter")
        .and_then(Value::as_str)
        .and_then(|not_after| {
            chrono::DateTime::parse_from_rfc3339(not_after)
                .ok()
                .map(|date| date.timestamp().max(0) as u64)
        })
        .unwrap_or_else(|| now_epoch() + 60 * 60);
    Ok((token.to_owned(), user_hash.to_owned(), expires_at))
}

pub(crate) fn xsts_failure(value: &Value) -> ServiceError {
    match value.get("XErr").and_then(Value::as_u64) {
        Some(2148916233) => error(
            "xbox_sign_in_no_profile",
            "That Microsoft account has no Xbox profile. Create one at xbox.com first.",
        ),
        Some(2148916235) => error(
            "xbox_sign_in_region",
            "Xbox Live is not available in this account's region.",
        ),
        Some(2148916238) => error(
            "xbox_sign_in_family",
            "That Xbox account is managed by a family group and must be added to a family first.",
        ),
        Some(2148916227) | Some(2148916229) => error(
            "xbox_sign_in_banned",
            "Xbox Live has suspended that account.",
        ),
        Some(code) => error(
            "xbox_sign_in_failed",
            format!("Xbox Live rejected the sign-in (XErr {code})"),
        ),
        None => error("xbox_sign_in_failed", "Xbox Live rejected the sign-in"),
    }
}

#[derive(Default)]
struct Profile {
    xuid: Option<String>,
    gamertag: Option<String>,
    gamerpic: Option<String>,
    gamerscore: Option<String>,
    account_tier: Option<String>,
}

fn read_profile(
    client: &Client,
    endpoints: &Endpoints,
    xsts_token: &str,
    user_hash: &str,
) -> Result<Profile, ServiceError> {
    crate::requests::check()?;
    let response = client
        .get(format!(
            "{}{}",
            endpoints.profile.trim_end_matches('/'),
            PROFILE_PATH
        ))
        .header(
            "Authorization",
            format!("XBL3.0 x={user_hash};{xsts_token}"),
        )
        .header("x-xbl-contract-version", "3")
        .header("Accept", "application/json")
        .timeout(Duration::from_secs(15))
        .send()
        .map_err(|failure| network("Could not read the Xbox profile", failure))?;
    if !response.status().is_success() {
        return Ok(Profile::default());
    }
    let value: Value = response
        .json()
        .map_err(|failure| network("Could not read the Xbox profile", failure))?;
    let Some(user) = value
        .get("profileUsers")
        .and_then(Value::as_array)
        .and_then(|users| users.first())
    else {
        return Ok(Profile::default());
    };
    let mut profile = Profile {
        xuid: user.get("id").and_then(Value::as_str).map(str::to_owned),
        ..Profile::default()
    };
    if let Some(settings) = user.get("settings").and_then(Value::as_array) {
        for setting in settings {
            let Some(name) = setting.get("id").and_then(Value::as_str) else {
                continue;
            };
            let Some(value) = setting.get("value").and_then(Value::as_str) else {
                continue;
            };
            match name {
                "Gamertag" => profile.gamertag = Some(value.to_owned()),
                "GameDisplayPicRaw" => profile.gamerpic = Some(value.to_owned()),
                "Gamerscore" => profile.gamerscore = Some(value.to_owned()),
                "AccountTier" => profile.account_tier = Some(value.to_owned()),
                _ => {}
            }
        }
    }
    Ok(profile)
}

/// Restores an account view from storage without a network call. The refresh
/// token is kept; the XSTS token is not, because it is short lived.
pub fn restore(stored: &Value) -> Option<Account> {
    let stored: StoredAccount = serde_json::from_value(stored.clone()).ok()?;
    if stored.refresh_token.is_empty() {
        return None;
    }
    Some(Account {
        xuid: stored.xuid,
        gamertag: stored.gamertag,
        gamerpic: stored.gamerpic,
        gamerscore: stored.gamerscore,
        account_tier: stored.account_tier,
        signed_in_at: stored.signed_in_at,
        refresh_token: stored.refresh_token,
        xsts_token: String::new(),
        user_hash: String::new(),
        xsts_expires_at: 0,
    })
}
