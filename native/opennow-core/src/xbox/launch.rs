//! Launch descriptors for the Xbox web player.
//!
//! Xbox Cloud Gaming streams exclusively through the play.xbox.com client, so
//! OpenNOW hands the signed-in web player a deep link instead of pretending to
//! speak the private streaming protocol. Every URL this module produces is
//! validated against the player host before it reaches the shell or the
//! embedded surface.
use crate::gfn::ServiceError;
use crate::xbox::catalog::{CloudTitle, player_slug};
use crate::xbox::settings::XboxSettings;
use serde_json::{Value, json};

pub const PLAYER_ORIGIN: &str = "https://play.xbox.com";
const MAXIMUM_PRODUCT_ID_CHARS: usize = 32;

fn error(message: impl Into<String>) -> ServiceError {
    ServiceError {
        code: "xbox_launch_failed",
        message: message.into(),
    }
}

fn valid_product_id(product_id: &str) -> bool {
    !product_id.is_empty()
        && product_id.chars().count() <= MAXIMUM_PRODUCT_ID_CHARS
        && product_id
            .chars()
            .all(|character| character.is_ascii_alphanumeric())
}

/// `https://play.xbox.com/play/games/{slug}/{productId}` is the route the web
/// player registers for a cloud title; the slug is cosmetic and the product id
/// is what the loader resolves.
pub fn player_url(product_id: &str, slug: &str) -> Result<String, ServiceError> {
    let product_id = product_id.trim().to_ascii_uppercase();
    if !valid_product_id(&product_id) {
        return Err(error("Invalid Xbox product id"));
    }
    let slug = slug.trim();
    let slug = if slug.is_empty() || slug.len() > 128 {
        "game"
    } else {
        slug
    };
    Ok(format!("{PLAYER_ORIGIN}/play/games/{slug}/{product_id}"))
}

pub struct Descriptor<'a> {
    pub title: &'a CloudTitle,
    pub settings: &'a XboxSettings,
}

impl Descriptor<'_> {
    pub fn value(&self) -> Result<Value, ServiceError> {
        let slug = player_slug(self.title);
        let url = player_url(&self.title.product_id, &slug)?;
        let target = self.settings.launch_target;
        Ok(json!({
            "productId": self.title.product_id,
            "title": self.title.title,
            "slug": slug,
            "url": url,
            "origin": PLAYER_ORIGIN,
            "target": target.as_str(),
            "fullscreen": self.settings.fullscreen,
            "flags": self.settings.player_flags(),
        }))
    }
}

pub fn describe(title: &CloudTitle, settings: &XboxSettings) -> Result<Value, ServiceError> {
    Descriptor { title, settings }.value()
}
