//! The public Game Pass cloud catalog.
//!
//! Xbox publishes the same data the web player uses without an account: a SIGL
//! gallery returns product ids, and the product endpoint hydrates them with
//! titles, artwork, capabilities and descriptions. Both endpoints are bounded,
//! paged, and independent of the signed-in account, so browsing works before
//! sign-in and never depends on a stream session.
use crate::gfn::ServiceError;
use reqwest::blocking::Client;
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use std::time::{Duration, Instant};

const MAXIMUM_BODY_BYTES: usize = 4 * 1024 * 1024;
const DISPLAY_CATALOG: &str = "https://displaycatalog.mp.microsoft.com";
const MAXIMUM_PAGE_SIZE: usize = 60;
const DEFAULT_PAGE_SIZE: usize = 24;
const MAXIMUM_SEARCH_RESULTS: usize = 40;
const GALLERY_CACHE_TTL: Duration = Duration::from_secs(10 * 60);
const PRODUCT_CACHE_TTL: Duration = Duration::from_secs(6 * 60 * 60);
const MAXIMUM_CACHED_PRODUCTS: usize = 1024;
const HYDRATE_BATCH: usize = 20;

/// A cloud gallery the player also exposes. Ids are the values Xbox publishes
/// for the web player's shelves; labels are localized by the shell.
pub const GALLERIES: [(&str, &str, &str); 6] = [
    (
        "most-popular",
        "e7590b22-e299-44db-ae22-25c61405454c",
        "Most popular",
    ),
    (
        "all-games",
        "29a81209-df6f-41fd-a528-2ae6b91f719c",
        "All cloud games",
    ),
    (
        "recently-added",
        "44a55037-770f-4bbf-bde5-a9fa27dba1da",
        "Recently added",
    ),
    (
        "leaving-soon",
        "393f05bf-e596-4ef6-9487-6d4fa0eab987",
        "Leaving soon",
    ),
    (
        "touch",
        "9c86f07a-f3e8-45ad-82a0-a1f759597059",
        "Touch controls",
    ),
    (
        "native-mkb",
        "8fa264dd-124f-4af3-97e8-596fcdf4b486",
        "Keyboard and mouse",
    ),
];

pub fn gallery_id(key: &str) -> Option<&'static str> {
    let key = key.trim().to_ascii_lowercase();
    GALLERIES
        .iter()
        .find(|(candidate, _, _)| *candidate == key)
        .map(|(_, id, _)| *id)
}

pub fn gallery_list() -> Value {
    Value::Array(
        GALLERIES
            .iter()
            .map(|(key, _, label)| json!({"key": key, "label": label}))
            .collect(),
    )
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Artwork {
    pub tile: String,
    pub poster: String,
    pub hero: String,
    pub box_art: String,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CloudTitle {
    pub product_id: String,
    pub title: String,
    pub publisher: String,
    pub developer: String,
    pub short_description: String,
    pub description: String,
    pub release_date: String,
    pub categories: Vec<String>,
    pub content_rating: String,
    pub xcloud_title_id: String,
    pub art: Artwork,
    pub screenshots: Vec<String>,
    /// `controller`, `mkb` and `touch` where Xbox advertises support.
    pub input: Vec<String>,
    /// True when Xbox lists the title on the cloud platform.
    pub cloud_playable: bool,
}

fn error(code: &'static str, message: impl Into<String>) -> ServiceError {
    ServiceError {
        code,
        message: message.into(),
    }
}

fn absolute(url: &str) -> String {
    let trimmed = url.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    if trimmed.starts_with("//") {
        format!("https:{trimmed}")
    } else {
        trimmed.to_owned()
    }
}

fn image(product: &Value, key: &str) -> String {
    product
        .get(key)
        .and_then(|image| image.get("URL"))
        .and_then(Value::as_str)
        .map(absolute)
        .unwrap_or_default()
}

fn text(product: &Value, key: &str) -> String {
    product
        .get(key)
        .and_then(Value::as_str)
        .unwrap_or_default()
        .trim()
        .to_owned()
}

fn strings(product: &Value, key: &str) -> Vec<String> {
    product
        .get(key)
        .and_then(Value::as_array)
        .map(|values| {
            values
                .iter()
                .filter_map(Value::as_str)
                .map(|value| value.trim().to_owned())
                .filter(|value| !value.is_empty())
                .collect()
        })
        .unwrap_or_default()
}

fn platforms(product: &Value) -> Vec<String> {
    strings(product, "AvailablePlatforms")
}

fn input_types(product: &Value) -> Vec<String> {
    let mut types = Vec::new();
    if let Some(offerings) = product.get("XCloudOfferings").and_then(Value::as_object) {
        for offering in offerings.values() {
            for input in strings(offering, "SupportedInputTypes") {
                let normalized = input.to_ascii_lowercase();
                if !types.contains(&normalized) {
                    types.push(normalized);
                }
            }
        }
    }
    types
}

/// The products endpoint keys its answer by product id and omits the id inside
/// each value, so the caller passes the id it asked for.
pub fn parse_title(product_id: &str, product: &Value) -> Option<CloudTitle> {
    let product_id = product_id.trim().to_ascii_uppercase();
    if product_id.is_empty() {
        return None;
    }
    let title = text(product, "ProductTitle");
    if title.is_empty() {
        return None;
    }
    let mut input = input_types(product);
    if input.is_empty() {
        input.push("controller".into());
    }
    Some(CloudTitle {
        product_id,
        title,
        publisher: text(product, "PublisherName"),
        developer: text(product, "DeveloperName"),
        short_description: text(product, "ProductDescriptionShort"),
        description: text(product, "ProductDescription"),
        release_date: text(product, "OriginalReleaseDate"),
        categories: strings(product, "Categories"),
        content_rating: text(product, "ContentRating"),
        xcloud_title_id: text(product, "XCloudTitleId"),
        art: Artwork {
            tile: image(product, "Image_Tile"),
            poster: image(product, "Image_Poster"),
            hero: image(product, "Image_Hero"),
            box_art: image(product, "Image_TitledHero"),
        },
        screenshots: product
            .get("Screenshots")
            .and_then(Value::as_array)
            .map(|screenshots| {
                screenshots
                    .iter()
                    .filter_map(|screenshot| screenshot.get("URL").and_then(Value::as_str))
                    .map(absolute)
                    .filter(|url| !url.is_empty())
                    .collect()
            })
            .unwrap_or_default(),
        input,
        cloud_playable: platforms(product)
            .iter()
            .any(|platform| platform.eq_ignore_ascii_case("xcloud")),
    })
}

/// A cloud title as a launch candidate for the player.
pub fn player_slug(title: &CloudTitle) -> String {
    let slug = title
        .xcloud_title_id
        .to_ascii_lowercase()
        .chars()
        .map(|character| {
            if character.is_ascii_alphanumeric() {
                character
            } else {
                '-'
            }
        })
        .collect::<String>();
    let trimmed = slug.trim_matches('-').to_owned();
    if trimmed.is_empty() {
        title
            .product_id
            .to_ascii_lowercase()
            .chars()
            .filter(|character| character.is_ascii_alphanumeric())
            .collect()
    } else {
        trimmed
    }
}

struct CachedGallery {
    ids: Vec<String>,
    fetched_at: Instant,
}

#[derive(Default)]
struct CachedProduct {
    title: Option<CloudTitle>,
    fetched_at: Option<Instant>,
}

pub struct Catalog {
    client: Client,
    base: String,
    search_base: String,
    galleries: std::collections::HashMap<String, CachedGallery>,
    products: std::collections::HashMap<String, CachedProduct>,
}

impl Catalog {
    pub fn new(client: Client, base: impl Into<String>) -> Self {
        Self {
            client,
            base: base.into().trim_end_matches('/').to_owned(),
            search_base: DISPLAY_CATALOG.to_owned(),
            galleries: std::collections::HashMap::new(),
            products: std::collections::HashMap::new(),
        }
    }

    /// Overrides the store autosuggest origin; tests point it at a mock.
    #[cfg(test)]
    pub fn with_search_base(mut self, base: impl Into<String>) -> Self {
        self.search_base = base.into().trim_end_matches('/').to_owned();
        self
    }

    fn get(
        &self,
        url: reqwest::blocking::RequestBuilder,
        context: &str,
    ) -> Result<Value, ServiceError> {
        crate::requests::check()?;
        let response = url
            .header("Accept", "application/json")
            .timeout(Duration::from_secs(25))
            .send()
            .map_err(|failure| ServiceError::network(context, failure))?;
        let status = response.status();
        let body = response
            .text()
            .map_err(|failure| ServiceError::network(context, failure))?;
        if body.len() > MAXIMUM_BODY_BYTES {
            return Err(error(
                "xbox_catalog_failed",
                "The Xbox catalog answer was too large",
            ));
        }
        if !status.is_success() {
            return Err(error(
                "xbox_catalog_failed",
                format!("The Xbox catalog answered {status}"),
            ));
        }
        serde_json::from_str(&body).map_err(|_| {
            error(
                "xbox_catalog_failed",
                "The Xbox catalog answer was malformed",
            )
        })
    }

    fn gallery_ids(
        &mut self,
        gallery: &str,
        market: &str,
        language: &str,
    ) -> Result<Vec<String>, ServiceError> {
        let key = format!("{gallery}|{market}|{language}");
        if let Some(cached) = self.galleries.get(&key)
            && cached.fetched_at.elapsed() < GALLERY_CACHE_TTL
        {
            return Ok(cached.ids.clone());
        }
        let url = format!(
            "{}/sigls/v3?id={gallery}&market={market}&language={language}&subscriptionContext=none&platformContext=PC",
            self.base
        );
        let value = self.get(
            self.client.get(&url),
            "Could not load the Xbox cloud catalog",
        )?;
        let Some(entries) = value.as_array() else {
            return Err(error(
                "xbox_catalog_failed",
                "The Xbox catalog list was not an array",
            ));
        };
        let mut ids = Vec::with_capacity(entries.len());
        for entry in entries {
            if let Some(id) = entry.get("id").and_then(Value::as_str) {
                let id = id.trim().to_owned();
                if !id.is_empty() && !ids.contains(&id) {
                    ids.push(id);
                }
            }
        }
        if ids.is_empty() {
            return Err(error(
                "xbox_catalog_empty",
                "The Xbox cloud catalog returned no games",
            ));
        }
        self.galleries.insert(
            key,
            CachedGallery {
                ids: ids.clone(),
                fetched_at: Instant::now(),
            },
        );
        Ok(ids)
    }

    fn hydrate(
        &mut self,
        ids: &[String],
        market: &str,
        language: &str,
    ) -> Result<Vec<CloudTitle>, ServiceError> {
        let mut titles = Vec::with_capacity(ids.len());
        let mut missing = Vec::new();
        for id in ids {
            match self.products.get(id) {
                Some(cached)
                    if cached
                        .fetched_at
                        .is_some_and(|fetched| fetched.elapsed() < PRODUCT_CACHE_TTL) =>
                {
                    if let Some(title) = &cached.title {
                        titles.push(title.clone());
                    }
                }
                _ => missing.push(id.clone()),
            }
        }
        if missing.is_empty() {
            return Ok(titles);
        }
        let url = format!(
            "{}/v3/products?market={market}&language={language}&hydration=RemoteHighSapphire0",
            self.base
        );
        // Xbox answers a bounded batch at a time; a 60-title gallery page or a
        // full search would otherwise exceed the request deadline.
        for chunk in missing.chunks(HYDRATE_BATCH) {
            crate::requests::check()?;
            let body = json!({ "Products": chunk });
            let value = self.get(
                self.client
                    .post(&url)
                    .header("Content-Type", "application/json")
                    .header("MS-CV", "Vv/EvHKpi6ljo23Os1JK1+.0")
                    .header("Calling-App-Name", "Xbox Cloud Gaming Web")
                    .header("Calling-App-Version", "24.1.51")
                    .json(&body),
                "Could not load Xbox game details",
            )?;
            let products = value
                .get("Products")
                .and_then(Value::as_object)
                .ok_or_else(|| {
                    error(
                        "xbox_catalog_failed",
                        "The Xbox catalog omitted the product map",
                    )
                })?;
            for id in chunk {
                let title = products
                    .get(id)
                    .and_then(|product| parse_title(id, product));
                self.products.insert(
                    id.clone(),
                    CachedProduct {
                        title: title.clone(),
                        fetched_at: Some(Instant::now()),
                    },
                );
                if let Some(title) = title {
                    titles.push(title);
                }
            }
        }
        self.trim_product_cache();
        Ok(titles)
    }

    fn trim_product_cache(&mut self) {
        if self.products.len() <= MAXIMUM_CACHED_PRODUCTS {
            return;
        }
        let mut entries = self
            .products
            .iter()
            .filter_map(|(id, cached)| cached.fetched_at.map(|fetched| (fetched, id.clone())))
            .collect::<Vec<_>>();
        entries.sort_by_key(|(fetched, _)| *fetched);
        for (_, id) in entries
            .into_iter()
            .take(self.products.len() - MAXIMUM_CACHED_PRODUCTS)
        {
            self.products.remove(&id);
        }
    }

    pub fn gallery(
        &mut self,
        gallery: &str,
        market: &str,
        language: &str,
        page: usize,
        page_size: usize,
    ) -> Result<Value, ServiceError> {
        let gallery = gallery.trim().to_ascii_lowercase();
        let id = gallery_id(&gallery)
            .ok_or_else(|| error("xbox_catalog_failed", "Unknown Xbox cloud gallery"))?;
        let page_size = page_size.clamp(1, MAXIMUM_PAGE_SIZE);
        let ids = self.gallery_ids(id, market, language)?;
        let total = ids.len();
        let page = page.min(total.saturating_sub(1) / page_size);
        let start = page * page_size;
        let slice = &ids[start..(start + page_size).min(total)];
        let titles = self.hydrate(slice, market, language)?;
        Ok(json!({
            "gallery": gallery,
            "market": market,
            "language": language,
            "total": total,
            "page": page,
            "pageSize": page_size,
            "hasMore": start + page_size < total,
            "titles": titles,
        }))
    }

    pub fn title(
        &mut self,
        product_id: &str,
        market: &str,
        language: &str,
    ) -> Result<Value, ServiceError> {
        let product_id = product_id.trim().to_ascii_uppercase();
        if product_id.is_empty() || product_id.len() > 32 {
            return Err(error("xbox_catalog_failed", "Invalid Xbox product id"));
        }
        let titles = self.hydrate(std::slice::from_ref(&product_id), market, language)?;
        let title = titles
            .into_iter()
            .next()
            .ok_or_else(|| error("xbox_catalog_failed", "Xbox does not publish that product"))?;
        Ok(json!({
            "market": market,
            "language": language,
            "title": title,
            "playerSlug": player_slug(&title),
        }))
    }

    /// Searches the store autosuggest and keeps only titles Xbox lists on the
    /// cloud platform, so a search result is always launchable.
    pub fn search(
        &mut self,
        query: &str,
        market: &str,
        language: &str,
    ) -> Result<Value, ServiceError> {
        let query = query.trim();
        if query.is_empty() {
            return Ok(json!({"query": "", "titles": []}));
        }
        if query.chars().count() > 80 {
            return Err(error("xbox_catalog_failed", "The search is too long"));
        }
        let url = format!(
            "{}/v7.0/productFamilies/autosuggest?market={market}&languages={language}&productFamilyNames=Games&query={}",
            self.search_base,
            url::form_urlencoded::byte_serialize(query.as_bytes()).collect::<String>()
        );
        let value = self.get(self.client.get(&url), "Could not search the Xbox catalog")?;
        let mut ids = Vec::new();
        if let Some(results) = value.get("Results").and_then(Value::as_array) {
            for family in results {
                let Some(products) = family.get("Products").and_then(Value::as_array) else {
                    continue;
                };
                for product in products {
                    if let Some(id) = product.get("ProductId").and_then(Value::as_str) {
                        let id = id.trim().to_owned();
                        if !id.is_empty() && !ids.contains(&id) {
                            ids.push(id);
                        }
                    }
                }
            }
        }
        ids.truncate(MAXIMUM_SEARCH_RESULTS);
        let titles = self.hydrate(&ids, market, language)?;
        let mut titles = titles
            .into_iter()
            .filter(|title| title.cloud_playable)
            .collect::<Vec<_>>();
        titles.sort_by_key(|title| {
            !title
                .title
                .to_ascii_lowercase()
                .starts_with(&query.to_ascii_lowercase())
        });
        Ok(json!({"query": query, "titles": titles}))
    }
}

pub fn page_size(value: Option<&Value>) -> usize {
    value
        .and_then(Value::as_u64)
        .map(|size| (size as usize).clamp(1, MAXIMUM_PAGE_SIZE))
        .unwrap_or(DEFAULT_PAGE_SIZE)
}
