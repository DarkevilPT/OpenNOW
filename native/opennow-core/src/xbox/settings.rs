//! Xbox Cloud Gaming preferences owned by the core.
//!
//! The values live in their own file next to the Xbox session so a catalog or
//! player change never has to migrate the GeForce NOW settings schema. Every
//! value is normalized on load and on write: the shell may send arbitrary JSON,
//! and the player surface must only ever receive bounded, known values.
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use std::fs;
use std::io;
use std::path::{Path, PathBuf};

const SETTINGS_FILE: &str = "xbox-settings.json";
const MAXIMUM_SETTINGS_BYTES: u64 = 64 * 1024;
const MAXIMUM_MARKET_CHARS: usize = 2;
const MAXIMUM_LANGUAGE_CHARS: usize = 16;
const MAXIMUM_REGION_CHARS: usize = 32;
const MAXIMUM_BITRATE_MBPS: u32 = 200;
const MINIMUM_BITRATE_MBPS: u32 = 5;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "kebab-case")]
pub enum Resolution {
    Auto,
    #[serde(rename = "720p")]
    P720,
    #[serde(rename = "1080p")]
    P1080,
    #[serde(rename = "1080p-hq")]
    P1080High,
}

impl Resolution {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Auto => "auto",
            Self::P720 => "720p",
            Self::P1080 => "1080p",
            Self::P1080High => "1080p-hq",
        }
    }

    fn parse(value: &Value) -> Option<Self> {
        match value.as_str()?.trim().to_ascii_lowercase().as_str() {
            "auto" => Some(Self::Auto),
            "720p" | "720" => Some(Self::P720),
            "1080p" | "1080" => Some(Self::P1080),
            "1080p-hq" | "1080phq" | "1080p_hq" => Some(Self::P1080High),
            _ => None,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "kebab-case")]
pub enum CodecProfile {
    Default,
    Low,
    Normal,
    High,
}

impl CodecProfile {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Default => "default",
            Self::Low => "low",
            Self::Normal => "normal",
            Self::High => "high",
        }
    }

    fn parse(value: &Value) -> Option<Self> {
        match value.as_str()?.trim().to_ascii_lowercase().as_str() {
            "default" => Some(Self::Default),
            "low" => Some(Self::Low),
            "normal" => Some(Self::Normal),
            "high" => Some(Self::High),
            _ => None,
        }
    }
}

/// Where a launched title opens.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "kebab-case")]
pub enum LaunchTarget {
    /// The in-app player surface when the build provides one.
    Embedded,
    /// The user's default browser.
    Browser,
}

impl LaunchTarget {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Embedded => "embedded",
            Self::Browser => "browser",
        }
    }

    fn parse(value: &Value) -> Option<Self> {
        match value.as_str()?.trim().to_ascii_lowercase().as_str() {
            "embedded" => Some(Self::Embedded),
            "browser" => Some(Self::Browser),
            _ => None,
        }
    }
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct XboxSettings {
    /// Game Pass market used for the catalog and the player URL, e.g. `US`.
    pub market: String,
    /// Catalog and player language, e.g. `en-US`.
    pub language: String,
    pub resolution: Resolution,
    /// Zero keeps the player's automatic bitrate.
    pub max_bitrate_mbps: u32,
    /// Zero keeps the player's automatic frame rate; otherwise 30, 60 or 120.
    pub max_fps: u32,
    pub codec_profile: CodecProfile,
    pub prevent_resolution_drops: bool,
    pub combine_audio_sources: bool,
    pub prefer_ipv6: bool,
    /// Preferred streaming region name, empty for automatic.
    pub server_region: String,
    pub launch_target: LaunchTarget,
    pub fullscreen: bool,
    /// Send the controller's Share/Back press as the Xbox guide button while
    /// the player surface owns input.
    pub guide_button_remap: bool,
}

impl Default for XboxSettings {
    fn default() -> Self {
        Self {
            market: "US".into(),
            language: "en-US".into(),
            resolution: Resolution::Auto,
            max_bitrate_mbps: 0,
            max_fps: 0,
            codec_profile: CodecProfile::Default,
            prevent_resolution_drops: true,
            combine_audio_sources: false,
            prefer_ipv6: false,
            server_region: String::new(),
            launch_target: LaunchTarget::Embedded,
            fullscreen: true,
            guide_button_remap: true,
        }
    }
}

fn bounded_chars(value: &str, maximum: usize) -> bool {
    !value.is_empty()
        && value.chars().count() <= maximum
        && value
            .chars()
            .all(|character| character.is_ascii_alphanumeric() || matches!(character, '-' | '_'))
}

pub fn normalize_market(value: &str) -> Option<String> {
    let market = value.trim().to_ascii_uppercase();
    (market.chars().count() == MAXIMUM_MARKET_CHARS
        && market
            .chars()
            .all(|character| character.is_ascii_uppercase()))
    .then_some(market)
}

/// Accepts `en-US`, `pt-BR`, `zh-Hant-TW` and rejects anything that is not a
/// bounded BCP-47-shaped tag.
pub fn normalize_language(value: &str) -> Option<String> {
    let trimmed = value.trim();
    if trimmed.is_empty()
        || trimmed.chars().count() > MAXIMUM_LANGUAGE_CHARS
        || !bounded_chars(trimmed, MAXIMUM_LANGUAGE_CHARS)
    {
        return None;
    }
    let mut parts = trimmed.split('-');
    let language = parts.next()?;
    if language.len() != 2
        || !language
            .chars()
            .all(|character| character.is_ascii_alphabetic())
    {
        return None;
    }
    let normalized = std::iter::once(language.to_ascii_lowercase())
        .chain(parts.map(|part| {
            if part.len() == 2 {
                part.to_ascii_uppercase()
            } else {
                let mut characters = part.chars();
                match characters.next() {
                    Some(first) => first.to_ascii_uppercase().to_string() + characters.as_str(),
                    None => String::new(),
                }
            }
        }))
        .collect::<Vec<_>>()
        .join("-");
    Some(normalized)
}

impl XboxSettings {
    /// Rewrites every field to a known, bounded value. Returns the fields that
    /// had to change so the shell can report them instead of silently drifting.
    pub fn normalize(&mut self) -> Vec<&'static str> {
        let mut changed = Vec::new();
        if let Some(market) = normalize_market(&self.market) {
            if market != self.market {
                changed.push("market");
                self.market = market;
            }
        } else {
            changed.push("market");
            self.market = XboxSettings::default().market;
        }
        if let Some(language) = normalize_language(&self.language) {
            if language != self.language {
                changed.push("language");
                self.language = language;
            }
        } else {
            changed.push("language");
            self.language = XboxSettings::default().language;
        }
        if self.max_bitrate_mbps != 0
            && !(MINIMUM_BITRATE_MBPS..=MAXIMUM_BITRATE_MBPS).contains(&self.max_bitrate_mbps)
        {
            changed.push("maxBitrateMbps");
            self.max_bitrate_mbps = if self.max_bitrate_mbps < MINIMUM_BITRATE_MBPS {
                MINIMUM_BITRATE_MBPS
            } else {
                MAXIMUM_BITRATE_MBPS
            };
        }
        if !matches!(self.max_fps, 0 | 30 | 60 | 120) {
            changed.push("maxFps");
            self.max_fps = 0;
        }
        let region = self.server_region.trim().to_ascii_uppercase();
        if region.chars().count() > MAXIMUM_REGION_CHARS
            || !region
                .chars()
                .all(|character| character.is_ascii_uppercase() || character.is_ascii_digit())
        {
            changed.push("serverRegion");
            self.server_region = String::new();
        } else if region != self.server_region {
            changed.push("serverRegion");
            self.server_region = region;
        }
        changed
    }

    /// Applies a partial update sent by the shell. Unknown keys are ignored,
    /// invalid values fall back to the previous value, and the merged settings
    /// are normalized before they are stored.
    pub fn merge(&mut self, patch: &Value) -> Vec<&'static str> {
        let Some(object) = patch.as_object() else {
            return Vec::new();
        };
        let mut changed = Vec::new();
        for (key, value) in object {
            match key.as_str() {
                "market" => {
                    if let Some(market) = value.as_str().and_then(normalize_market)
                        && market != self.market
                    {
                        self.market = market;
                        changed.push("market");
                    }
                }
                "language" => {
                    if let Some(language) = value.as_str().and_then(normalize_language)
                        && language != self.language
                    {
                        self.language = language;
                        changed.push("language");
                    }
                }
                "resolution" => {
                    if let Some(resolution) = Resolution::parse(value)
                        && resolution != self.resolution
                    {
                        self.resolution = resolution;
                        changed.push("resolution");
                    }
                }
                "maxBitrateMbps" => {
                    if let Some(bitrate) = value.as_u64().map(|bitrate| bitrate as u32)
                        && bitrate != self.max_bitrate_mbps
                    {
                        self.max_bitrate_mbps = bitrate;
                        changed.push("maxBitrateMbps");
                    }
                }
                "maxFps" => {
                    if let Some(fps) = value.as_u64().map(|fps| fps as u32)
                        && fps != self.max_fps
                    {
                        self.max_fps = fps;
                        changed.push("maxFps");
                    }
                }
                "codecProfile" => {
                    if let Some(profile) = CodecProfile::parse(value)
                        && profile != self.codec_profile
                    {
                        self.codec_profile = profile;
                        changed.push("codecProfile");
                    }
                }
                "preventResolutionDrops" => {
                    if let Some(enabled) = value.as_bool()
                        && enabled != self.prevent_resolution_drops
                    {
                        self.prevent_resolution_drops = enabled;
                        changed.push("preventResolutionDrops");
                    }
                }
                "combineAudioSources" => {
                    if let Some(enabled) = value.as_bool()
                        && enabled != self.combine_audio_sources
                    {
                        self.combine_audio_sources = enabled;
                        changed.push("combineAudioSources");
                    }
                }
                "preferIpv6" => {
                    if let Some(enabled) = value.as_bool()
                        && enabled != self.prefer_ipv6
                    {
                        self.prefer_ipv6 = enabled;
                        changed.push("preferIpv6");
                    }
                }
                "serverRegion" => {
                    if let Some(region) = value.as_str() {
                        let normalized = region.trim().to_ascii_uppercase();
                        if normalized != self.server_region {
                            self.server_region = normalized;
                            changed.push("serverRegion");
                        }
                    }
                }
                "launchTarget" => {
                    if let Some(target) = LaunchTarget::parse(value)
                        && target != self.launch_target
                    {
                        self.launch_target = target;
                        changed.push("launchTarget");
                    }
                }
                "fullscreen" => {
                    if let Some(enabled) = value.as_bool()
                        && enabled != self.fullscreen
                    {
                        self.fullscreen = enabled;
                        changed.push("fullscreen");
                    }
                }
                "guideButtonRemap" => {
                    if let Some(enabled) = value.as_bool()
                        && enabled != self.guide_button_remap
                    {
                        self.guide_button_remap = enabled;
                        changed.push("guideButtonRemap");
                    }
                }
                _ => {}
            }
        }
        changed.extend(self.normalize());
        changed.sort_unstable();
        changed.dedup();
        changed
    }

    pub fn to_value(&self) -> Value {
        serde_json::to_value(self).unwrap_or_else(|_| json!({}))
    }

    /// The settings that the player surface applies through its injected
    /// bridge. Keeping this explicit means the shell, the core and the surface
    /// cannot disagree about the flag names.
    pub fn player_flags(&self) -> Value {
        json!({
            "resolution": self.resolution.as_str(),
            "maxBitrateMbps": self.max_bitrate_mbps,
            "maxFps": self.max_fps,
            "codecProfile": self.codec_profile.as_str(),
            "preventResolutionDrops": self.prevent_resolution_drops,
            "combineAudioSources": self.combine_audio_sources,
            "preferIpv6": self.prefer_ipv6,
            "serverRegion": if self.server_region.is_empty() { Value::Null } else { json!(self.server_region) },
            "guideButtonRemap": self.guide_button_remap,
            "fullscreen": self.fullscreen,
        })
    }
}

#[derive(Debug)]
pub struct SettingsStore {
    path: PathBuf,
    settings: XboxSettings,
}

fn default_path(data_dir: &Path) -> PathBuf {
    data_dir.join(SETTINGS_FILE)
}

fn read_settings(path: &Path) -> io::Result<Option<XboxSettings>> {
    let metadata = match fs::metadata(path) {
        Ok(metadata) => metadata,
        Err(error) if error.kind() == io::ErrorKind::NotFound => return Ok(None),
        Err(error) => return Err(error),
    };
    if metadata.len() > MAXIMUM_SETTINGS_BYTES {
        return Err(io::Error::new(
            io::ErrorKind::InvalidData,
            "Xbox settings file is too large",
        ));
    }
    let raw = fs::read_to_string(path)?;
    let mut settings: XboxSettings = serde_json::from_str(&raw).unwrap_or_default();
    settings.normalize();
    Ok(Some(settings))
}

fn write_atomically(path: &Path, value: &Value) -> io::Result<()> {
    let temporary = path.with_extension("json.tmp");
    let mut raw = serde_json::to_vec_pretty(value).map_err(io::Error::other)?;
    raw.push(b'\n');
    fs::write(&temporary, raw)?;
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        fs::set_permissions(&temporary, fs::Permissions::from_mode(0o600))?;
    }
    fs::rename(&temporary, path)
}

impl SettingsStore {
    pub fn load(data_dir: &Path) -> Self {
        let path = default_path(data_dir);
        let settings = read_settings(&path).ok().flatten().unwrap_or_default();
        Self { path, settings }
    }

    pub fn settings(&self) -> &XboxSettings {
        &self.settings
    }

    pub fn value(&self) -> Value {
        self.settings.to_value()
    }

    /// Merges a partial update and persists it. A failed write restores the
    /// previous settings so the caller never observes a value that is not on
    /// disk.
    pub fn update(&mut self, patch: &Value) -> Result<(Value, Vec<&'static str>), String> {
        let previous = self.settings.clone();
        let changed = self.settings.merge(patch);
        if changed.is_empty() {
            return Ok((self.value(), changed));
        }
        if let Err(error) = write_atomically(&self.path, &self.settings.to_value()) {
            self.settings = previous;
            return Err(format!("Could not save Xbox settings: {error}"));
        }
        Ok((self.value(), changed))
    }

    pub fn reset(&mut self) -> Result<Value, String> {
        let previous = self.settings.clone();
        self.settings = XboxSettings::default();
        if let Err(error) = write_atomically(&self.path, &self.settings.to_value()) {
            self.settings = previous;
            return Err(format!("Could not reset Xbox settings: {error}"));
        }
        Ok(self.value())
    }
}
