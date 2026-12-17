//! Xbox Cloud Gaming provider.
//!
//! Owns the Microsoft device sign-in, the signed-in Xbox profile, the public
//! cloud catalog and the launch descriptors for the play.xbox.com player. The
//! shell never sees a token: only the public account view crosses the protocol
//! boundary, and the refresh token stays in a 0600 file in the data directory.
mod auth;
mod catalog;
mod launch;
mod settings;
#[cfg(test)]
mod tests;

use crate::gfn::ServiceError;
use reqwest::blocking::Client;
use serde_json::{Value, json};
use std::fs;
use std::io;
use std::path::{Path, PathBuf};
use std::sync::Mutex;
use std::time::Duration;

const SESSION_FILE: &str = "xbox-session.json";
const CATALOG_BASE: &str = "https://catalog.gamepass.com";
const MAXIMUM_SESSION_BYTES: u64 = 8 * 1024;

fn error(code: &'static str, message: impl Into<String>) -> ServiceError {
    ServiceError {
        code,
        message: message.into(),
    }
}

fn client() -> Result<Client, ServiceError> {
    Client::builder()
        .connect_timeout(Duration::from_secs(10))
        .timeout(Duration::from_secs(25))
        .redirect(reqwest::redirect::Policy::limited(3))
        .user_agent(concat!("OpenNOW/", env!("CARGO_PKG_VERSION")))
        .build()
        .map_err(|_| error("xbox_unavailable", "Could not create the Xbox HTTP client"))
}

#[derive(Default)]
struct AuthState {
    account: Option<auth::Account>,
    pending: Option<auth::DeviceLogin>,
    loaded: bool,
}

pub struct XboxService {
    client: Client,
    endpoints: auth::Endpoints,
    data_dir: PathBuf,
    settings: Mutex<settings::SettingsStore>,
    catalog: Mutex<catalog::Catalog>,
    auth: Mutex<AuthState>,
}

impl XboxService {
    pub fn new(data_dir: &Path) -> Result<Self, ServiceError> {
        let client = client()?;
        let catalog = catalog::Catalog::new(client.clone(), CATALOG_BASE);
        Ok(Self {
            client,
            endpoints: auth::Endpoints::default(),
            data_dir: data_dir.to_path_buf(),
            settings: Mutex::new(settings::SettingsStore::load(data_dir)),
            catalog: Mutex::new(catalog),
            auth: Mutex::new(AuthState::default()),
        })
    }

    /// Test-only constructor with injectable service origins.
    /// Test-only constructor pointed at a mock origin for every service.
    #[cfg(test)]
    pub(crate) fn with_origins(data_dir: &Path, origin: &str, client: Client) -> Self {
        let endpoints = auth::Endpoints {
            login: origin.to_owned(),
            xsts: origin.to_owned(),
            profile: origin.to_owned(),
        };
        Self {
            catalog: Mutex::new(
                catalog::Catalog::new(client.clone(), origin).with_search_base(origin),
            ),
            client,
            endpoints,
            data_dir: data_dir.to_path_buf(),
            settings: Mutex::new(settings::SettingsStore::load(data_dir)),
            auth: Mutex::new(AuthState::default()),
        }
    }

    fn session_path(&self) -> PathBuf {
        self.data_dir.join(SESSION_FILE)
    }

    fn read_stored_session(&self) -> Option<auth::Account> {
        let metadata = fs::metadata(self.session_path()).ok()?;
        if metadata.len() > MAXIMUM_SESSION_BYTES {
            return None;
        }
        let raw = fs::read_to_string(self.session_path()).ok()?;
        let value: Value = serde_json::from_str(&raw).ok()?;
        auth::restore(&value)
    }

    fn write_session(&self, account: &auth::Account) -> Result<(), ServiceError> {
        let path = self.session_path();
        let temporary = path.with_extension("json.tmp");
        let mut raw = serde_json::to_vec_pretty(&account.stored()).map_err(|_| {
            error(
                "xbox_sign_in_failed",
                "Could not serialize the Xbox session",
            )
        })?;
        raw.push(b'\n');
        fs::write(&temporary, raw).map_err(|failure| {
            error(
                "xbox_sign_in_failed",
                format!("Could not store the Xbox session: {failure}"),
            )
        })?;
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let _ = fs::set_permissions(&temporary, fs::Permissions::from_mode(0o600));
        }
        fs::rename(&temporary, &path).map_err(|failure| {
            error(
                "xbox_sign_in_failed",
                format!("Could not store the Xbox session: {failure}"),
            )
        })
    }

    fn clear_session(&self) -> io::Result<()> {
        match fs::remove_file(self.session_path()) {
            Ok(()) => Ok(()),
            Err(failure) if failure.kind() == io::ErrorKind::NotFound => Ok(()),
            Err(failure) => Err(failure),
        }
    }

    fn load_once(&self, state: &mut AuthState) {
        if state.loaded {
            return;
        }
        state.loaded = true;
        state.account = self.read_stored_session();
    }

    pub fn galleries(&self) -> Result<Value, ServiceError> {
        Ok(json!({"galleries": catalog::gallery_list()}))
    }

    pub fn settings_value(&self) -> Result<Value, ServiceError> {
        let settings = self
            .settings
            .lock()
            .map_err(|_| error("xbox_unavailable", "Xbox settings are unavailable"))?;
        Ok(settings.value())
    }

    pub fn update_settings(&self, params: &Value) -> Result<Value, ServiceError> {
        let patch = params.get("settings").unwrap_or(params);
        let mut settings = self
            .settings
            .lock()
            .map_err(|_| error("xbox_unavailable", "Xbox settings are unavailable"))?;
        let patch = if patch.is_object() {
            patch.clone()
        } else {
            return Err(error(
                "xbox_settings_invalid",
                "Xbox settings must be an object",
            ));
        };
        let (value, changed) = settings
            .update(&patch)
            .map_err(|message| error("xbox_settings_invalid", message))?;
        Ok(json!({"settings": value, "changed": changed}))
    }

    pub fn reset_settings(&self) -> Result<Value, ServiceError> {
        let mut settings = self
            .settings
            .lock()
            .map_err(|_| error("xbox_unavailable", "Xbox settings are unavailable"))?;
        let value = settings
            .reset()
            .map_err(|message| error("xbox_settings_invalid", message))?;
        Ok(json!({"settings": value}))
    }

    fn market_and_language(&self) -> (String, String) {
        match self.settings.lock() {
            Ok(settings) => (
                settings.settings().market.clone(),
                settings.settings().language.clone(),
            ),
            Err(_) => ("US".to_owned(), "en-US".to_owned()),
        }
    }

    pub fn gallery(&self, params: &Value) -> Result<Value, ServiceError> {
        let gallery = params
            .get("gallery")
            .and_then(Value::as_str)
            .unwrap_or("most-popular");
        let page = params
            .get("page")
            .and_then(Value::as_u64)
            .unwrap_or(0)
            .min(200) as usize;
        let page_size = catalog::page_size(params.get("pageSize"));
        let (market, language) = self.market_and_language();
        let mut catalog = self
            .catalog
            .lock()
            .map_err(|_| error("xbox_unavailable", "The Xbox catalog is unavailable"))?;
        catalog
            .gallery(gallery, &market, &language, page, page_size)
            .map_err(normalize_catalog_error)
    }

    pub fn title(&self, params: &Value) -> Result<Value, ServiceError> {
        let product_id = params
            .get("productId")
            .and_then(Value::as_str)
            .ok_or_else(|| error("xbox_catalog_failed", "A product id is required"))?;
        let (market, language) = self.market_and_language();
        let mut catalog = self
            .catalog
            .lock()
            .map_err(|_| error("xbox_unavailable", "The Xbox catalog is unavailable"))?;
        catalog
            .title(product_id, &market, &language)
            .map_err(normalize_catalog_error)
    }

    pub fn search(&self, params: &Value) -> Result<Value, ServiceError> {
        let query = params.get("query").and_then(Value::as_str).unwrap_or("");
        let (market, language) = self.market_and_language();
        let mut catalog = self
            .catalog
            .lock()
            .map_err(|_| error("xbox_unavailable", "The Xbox catalog is unavailable"))?;
        catalog
            .search(query, &market, &language)
            .map_err(normalize_catalog_error)
    }

    pub fn session(&self) -> Result<Value, ServiceError> {
        let mut state = self
            .auth
            .lock()
            .map_err(|_| error("xbox_unavailable", "The Xbox account is unavailable"))?;
        self.load_once(&mut state);
        Ok(match &state.account {
            Some(account) => account.public_view(),
            None => json!({"signedIn": false}),
        })
    }

    pub fn sign_in_start(&self) -> Result<Value, ServiceError> {
        let login = auth::start(&self.client, &self.endpoints)?;
        let mut state = self
            .auth
            .lock()
            .map_err(|_| error("xbox_unavailable", "The Xbox account is unavailable"))?;
        self.load_once(&mut state);
        let view = login.public_view();
        state.pending = Some(login);
        Ok(json!({"status": "pending", "signIn": view}))
    }

    pub fn sign_in_poll(&self) -> Result<Value, ServiceError> {
        let mut state = self
            .auth
            .lock()
            .map_err(|_| error("xbox_unavailable", "The Xbox account is unavailable"))?;
        self.load_once(&mut state);
        let Some(mut login) = state.pending.take() else {
            return Err(error(
                "xbox_sign_in_idle",
                "No Xbox sign-in is waiting for approval",
            ));
        };
        let outcome = auth::poll(&self.client, &self.endpoints, &mut login);
        match outcome {
            Ok(auth::PollOutcome::Pending { retry_after }) => {
                let view = login.public_view();
                state.pending = Some(login);
                Ok(json!({
                    "status": "pending",
                    "signIn": view,
                    "retryAfterMs": retry_after.as_millis().min(u64::MAX as u128) as u64,
                }))
            }
            Ok(auth::PollOutcome::SignedIn(account)) => {
                self.write_session(&account)?;
                let view = account.public_view();
                state.account = Some(account);
                Ok(json!({"status": "signed-in", "account": view}))
            }
            Err(failure) => {
                state.pending = None;
                Err(failure)
            }
        }
    }

    pub fn sign_in_cancel(&self) -> Result<Value, ServiceError> {
        let mut state = self
            .auth
            .lock()
            .map_err(|_| error("xbox_unavailable", "The Xbox account is unavailable"))?;
        state.pending = None;
        Ok(json!({"cancelled": true}))
    }

    pub fn sign_out(&self) -> Result<Value, ServiceError> {
        let mut state = self
            .auth
            .lock()
            .map_err(|_| error("xbox_unavailable", "The Xbox account is unavailable"))?;
        state.account = None;
        state.pending = None;
        self.clear_session().map_err(|failure| {
            error(
                "xbox_sign_in_failed",
                format!("Could not clear the Xbox session: {failure}"),
            )
        })?;
        Ok(json!({"signedIn": false}))
    }

    /// Re-signs in from the stored refresh token. The XSTS token is short
    /// lived, so callers refresh before any Xbox Live request that needs it.
    pub fn refresh_account(&self) -> Result<Value, ServiceError> {
        let mut state = self
            .auth
            .lock()
            .map_err(|_| error("xbox_unavailable", "The Xbox account is unavailable"))?;
        self.load_once(&mut state);
        let Some(account) = state.account.clone() else {
            return Err(error(
                "xbox_sign_in_required",
                "No Xbox account is signed in",
            ));
        };
        match auth::refresh(&self.client, &self.endpoints, &account.refresh_token) {
            Ok(account) => {
                self.write_session(&account)?;
                let view = account.public_view();
                state.account = Some(account);
                Ok(json!({"status": "signed-in", "account": view}))
            }
            Err(failure) => {
                if failure.code == "xbox_sign_in_expired" {
                    state.account = None;
                    let _ = self.clear_session();
                }
                Err(failure)
            }
        }
    }

    pub fn launch(&self, params: &Value) -> Result<Value, ServiceError> {
        let product_id = params
            .get("productId")
            .and_then(Value::as_str)
            .ok_or_else(|| error("xbox_launch_failed", "A product id is required"))?;
        let (market, language) = self.market_and_language();
        let mut catalog = self
            .catalog
            .lock()
            .map_err(|_| error("xbox_unavailable", "The Xbox catalog is unavailable"))?;
        let value = catalog
            .title(product_id, &market, &language)
            .map_err(normalize_catalog_error)?;
        let title: catalog::CloudTitle =
            serde_json::from_value(value.get("title").cloned().unwrap_or_else(|| json!({})))
                .map_err(|_| error("xbox_launch_failed", "The Xbox title could not be resolved"))?;
        let settings = self
            .settings
            .lock()
            .map_err(|_| error("xbox_unavailable", "Xbox settings are unavailable"))?;
        let descriptor = launch::describe(&title, settings.settings())?;
        Ok(json!({"launch": descriptor}))
    }
}

/// Catalog failures keep their code so the shell can distinguish "Xbox has no
/// such game" from "the network failed" and offer the right recovery.
fn normalize_catalog_error(failure: ServiceError) -> ServiceError {
    if failure.code == "network_error" {
        return error(
            "xbox_catalog_offline",
            format!("The Xbox catalog is unreachable: {}", failure.message),
        );
    }
    failure
}
