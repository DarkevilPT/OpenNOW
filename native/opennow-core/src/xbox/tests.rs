use super::*;
use crate::gfn::tests::mock_requests;
use crate::xbox::settings::XboxSettings;
use serde_json::{Value, json};
use std::time::Duration;

fn test_client() -> Client {
    Client::builder().no_proxy().build().unwrap()
}

fn product(id: &str, title: &str, cloud: bool) -> Value {
    let platforms = if cloud {
        json!(["PC", "XCloud"])
    } else {
        json!(["PC"])
    };
    let _ = id;
    json!({
        "ProductTitle": title,
        "ProductDescription": format!("{title} description"),
        "ProductDescriptionShort": format!("{title} short"),
        "PublisherName": "Fixture Publisher",
        "DeveloperName": "Fixture Developer",
        "OriginalReleaseDate": "2024-03-19T00:00:00.000Z",
        "Categories": ["Action & adventure"],
        "ContentRating": "PEGI 12",
        "XCloudTitleId": title.to_uppercase().replace(' ', ""),
        "AvailablePlatforms": platforms,
        "XCloudOfferings": {"XGPU": {"SupportedInputTypes": ["controller", "mkb"]}},
        "Image_Tile": {"URL": "//store-images.s-microsoft.com/tile"},
        "Image_Poster": {"URL": "//store-images.s-microsoft.com/poster"},
        "Image_Hero": {"URL": "//store-images.s-microsoft.com/hero"},
        "Image_TitledHero": {"URL": "//store-images.s-microsoft.com/box"},
        "Screenshots": [{"URL": "//store-images.s-microsoft.com/shot"}],
    })
}

#[test]
fn device_code_answer_requires_a_user_and_device_code() {
    let missing_user = json!({"device_code": "device", "expires_in": 900});
    assert_eq!(
        auth::parse_device_code(&missing_user).unwrap_err().code,
        "xbox_sign_in_unavailable"
    );
    let missing_device = json!({"user_code": "ABCD1234"});
    assert_eq!(
        auth::parse_device_code(&missing_device).unwrap_err().code,
        "xbox_sign_in_unavailable"
    );
    let valid = json!({
        "user_code": "ABCD1234",
        "device_code": "device",
        "verification_uri": "https://evil.invalid/link",
        "interval": 7,
        "expires_in": 900,
    });
    let login = auth::parse_device_code(&valid).unwrap();
    assert_eq!(login.user_code, "ABCD1234");
    // The verification URL is fixed by the core, never taken from the answer.
    assert_eq!(login.verification_uri, "https://www.microsoft.com/link");
    assert_eq!(login.interval, Duration::from_secs(7));
}

#[test]
fn xsts_families_map_to_actionable_errors() {
    let no_profile = json!({"Identity": "0", "XErr": 2148916233u64});
    assert_eq!(
        auth::xsts_failure(&no_profile).code,
        "xbox_sign_in_no_profile"
    );
    let region = json!({"XErr": 2148916235u64});
    assert_eq!(auth::xsts_failure(&region).code, "xbox_sign_in_region");
    let family = json!({"XErr": 2148916238u64});
    assert_eq!(auth::xsts_failure(&family).code, "xbox_sign_in_family");
    let unknown = json!({"XErr": 2148916000u64});
    let failure = auth::xsts_failure(&unknown);
    assert_eq!(failure.code, "xbox_sign_in_failed");
    assert!(failure.message.contains("2148916000"));
}

#[test]
fn sign_in_polls_pending_then_completes_with_the_profile() {
    let responses = vec![
        (
            200,
            json!({
                "user_code": "ABCD1234",
                "device_code": "device-code",
                "verification_uri": "https://www.microsoft.com/link",
                "interval": 1,
                "expires_in": 900,
            }),
        ),
        (200, json!({"error": "authorization_pending"})),
        (
            200,
            json!({"access_token": "user-token", "refresh_token": "refresh-token"}),
        ),
        (
            200,
            json!({
                "Token": "xsts-token",
                "DisplayClaims": {"xui": [{"uhs": "1234567890"}]},
                "NotAfter": "2030-01-01T00:00:00.000Z",
            }),
        ),
        (
            200,
            json!({
                "profileUsers": [{
                    "id": "1234567890",
                    "settings": [
                        {"id": "Gamertag", "value": "Fixture Fox"},
                        {"id": "Gamerscore", "value": "12345"},
                        {"id": "GameDisplayPicRaw", "value": "https://images.example/avatar"},
                        {"id": "AccountTier", "value": "Gold"}
                    ]
                }]
            }),
        ),
    ];
    let (origin, worker) = mock_requests(responses, |_, _| {});
    let data_dir = tempfile::tempdir().unwrap();
    let service = XboxService::with_origins(data_dir.path(), &origin, test_client());

    let started = service.sign_in_start().unwrap();
    assert_eq!(started["status"], "pending");
    assert_eq!(started["signIn"]["userCode"], "ABCD1234");

    let pending = service.sign_in_poll().unwrap();
    assert_eq!(pending["status"], "pending");
    assert!(pending["retryAfterMs"].as_u64().unwrap() > 0);

    // The core paces polls itself: wait out the issued interval.
    std::thread::sleep(Duration::from_millis(1100));
    let signed_in = service.sign_in_poll().unwrap();
    assert_eq!(signed_in["status"], "signed-in");
    assert_eq!(signed_in["account"]["gamertag"], "Fixture Fox");
    assert_eq!(signed_in["account"]["userId"], "1234567890");
    assert_eq!(
        signed_in["account"]["gamerpic"],
        "https://images.example/avatar"
    );

    // Only the public view is exposed; tokens never cross the boundary.
    let encoded = signed_in.to_string();
    assert!(!encoded.contains("refresh-token"));
    assert!(!encoded.contains("xsts-token"));
    assert!(!encoded.contains("user-token"));

    let session = service.session().unwrap();
    assert_eq!(session["signedIn"], true);
    assert_eq!(session["gamertag"], "Fixture Fox");

    service.sign_out().unwrap();
    assert_eq!(service.session().unwrap()["signedIn"], false);
    drop(worker);
}

#[test]
fn a_scanned_token_without_a_refresh_token_is_rejected() {
    let (origin, worker) = mock_requests(
        vec![
            (
                200,
                json!({
                    "user_code": "ABCD1234",
                    "device_code": "device-code",
                    "interval": 1,
                    "expires_in": 900,
                }),
            ),
            (200, json!({"access_token": "user-token"})),
        ],
        |_, _| {},
    );
    let data_dir = tempfile::tempdir().unwrap();
    let service = XboxService::with_origins(data_dir.path(), &origin, test_client());
    service.sign_in_start().unwrap();
    std::thread::sleep(Duration::from_millis(1100));
    let failure = service.sign_in_poll().unwrap_err();
    assert_eq!(failure.code, "xbox_sign_in_failed");
    assert_eq!(service.session().unwrap()["signedIn"], false);
    drop(worker);
}

#[test]
fn signed_in_session_survives_a_restart() {
    let data_dir = tempfile::tempdir().unwrap();
    let service = XboxService::with_origins(data_dir.path(), "http://127.0.0.1:9", test_client());
    let account = auth::Account {
        xuid: "42".into(),
        gamertag: "Stored Fox".into(),
        gamerpic: "https://images.example/a".into(),
        gamerscore: "900".into(),
        account_tier: "Gold".into(),
        signed_in_at: 1,
        refresh_token: "stored-refresh".into(),
        xsts_token: String::new(),
        user_hash: String::new(),
        xsts_expires_at: 0,
    };
    service.write_session(&account).unwrap();
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let mode = std::fs::metadata(data_dir.path().join("xbox-session.json"))
            .unwrap()
            .permissions()
            .mode();
        assert_eq!(mode & 0o777, 0o600);
    }
    let restarted = XboxService::with_origins(data_dir.path(), "http://127.0.0.1:9", test_client());
    let session = restarted.session().unwrap();
    assert_eq!(session["gamertag"], "Stored Fox");
    assert_eq!(session["signedIn"], true);
    assert!(!session.to_string().contains("stored-refresh"));
}

#[test]
fn settings_reject_unknown_and_out_of_range_values() {
    let data_dir = tempfile::tempdir().unwrap();
    let service = XboxService::with_origins(data_dir.path(), "http://127.0.0.1:9", test_client());
    let defaults = service.settings_value().unwrap();
    assert_eq!(defaults["market"], "US");
    assert_eq!(defaults["language"], "en-US");
    assert_eq!(defaults["resolution"], "auto");

    let updated = service
        .update_settings(&json!({"settings": {
            "market": "gb",
            "language": "pt-br",
            "resolution": "1080p-hq",
            "maxBitrateMbps": 900,
            "maxFps": 45,
            "serverRegion": "uksouth",
            "launchTarget": "browser",
            "unknownKey": true
        }}))
        .unwrap();
    assert_eq!(updated["settings"]["market"], "GB");
    assert_eq!(updated["settings"]["language"], "pt-BR");
    assert_eq!(updated["settings"]["resolution"], "1080p-hq");
    assert_eq!(updated["settings"]["maxBitrateMbps"], 200);
    assert_eq!(updated["settings"]["maxFps"], 0);
    assert_eq!(updated["settings"]["serverRegion"], "UKSOUTH");
    assert_eq!(updated["settings"]["launchTarget"], "browser");
    assert!(updated["settings"].get("unknownKey").is_none());

    let rejected = service
        .update_settings(&json!({"settings": {"market": "United Kingdom", "language": "english"}}))
        .unwrap();
    assert_eq!(rejected["settings"]["market"], "GB");
    assert_eq!(rejected["settings"]["language"], "pt-BR");

    let restarted = XboxService::with_origins(data_dir.path(), "http://127.0.0.1:9", test_client());
    assert_eq!(restarted.settings_value().unwrap()["market"], "GB");
}

#[test]
fn product_payload_becomes_a_launchable_cloud_title() {
    let title = catalog::parse_title(
        "9P8LR42PTRGJ",
        &product("9P8LR42PTRGJ", "Halo Infinite", true),
    )
    .unwrap();
    assert_eq!(title.product_id, "9P8LR42PTRGJ");
    assert_eq!(title.title, "Halo Infinite");
    assert_eq!(title.art.hero, "https://store-images.s-microsoft.com/hero");
    assert_eq!(
        title.screenshots[0],
        "https://store-images.s-microsoft.com/shot"
    );
    assert!(title.cloud_playable);
    assert_eq!(title.input, vec!["controller", "mkb"]);
    assert_eq!(catalog::player_slug(&title), "haloinfinite");
    assert!(catalog::parse_title("", &json!({"ProductTitle": "No id"})).is_none());
    assert!(catalog::parse_title("AAA", &json!({"ProductTitle": ""})).is_none());
}

#[test]
fn gallery_pages_over_the_sigl_and_hydrates_only_the_page() {
    let (origin, worker) = mock_requests(
        vec![
            (200, json!([{"id": "AAA"}, {"id": "BBB"}, {"id": "CCC"}])),
            (
                200,
                json!({"Products": {
                    "AAA": product("AAA", "Alpha", true),
                    "BBB": product("BBB", "Bravo", true)
                }}),
            ),
        ],
        |index, request| {
            if index == 0 {
                assert!(request.contains("/sigls/v3?id=e7590b22-e299-44db-ae22-25c61405454c"));
                assert!(request.contains("platformContext=PC"));
            } else {
                assert!(request.contains("\"Products\":[\"AAA\",\"BBB\"]"));
            }
        },
    );
    let data_dir = tempfile::tempdir().unwrap();
    let service = XboxService::with_origins(data_dir.path(), &origin, test_client());
    let page = service
        .gallery(&json!({"gallery": "most-popular", "pageSize": 2}))
        .unwrap();
    assert_eq!(page["total"], 3);
    assert_eq!(page["hasMore"], true);
    assert_eq!(page["titles"].as_array().unwrap().len(), 2);
    assert_eq!(page["titles"][0]["title"], "Alpha");
    drop(worker);
}

#[test]
fn unknown_gallery_is_reported_without_a_request() {
    let (origin, worker) = mock_requests(vec![], |_, _| {});
    let data_dir = tempfile::tempdir().unwrap();
    let service = XboxService::with_origins(data_dir.path(), &origin, test_client());
    let failure = service
        .gallery(&json!({"gallery": "not-a-shelf"}))
        .unwrap_err();
    assert_eq!(failure.code, "xbox_catalog_failed");
    drop(worker);
}

#[test]
fn search_keeps_only_cloud_playable_titles() {
    let (origin, worker) = mock_requests(
        vec![
            (
                200,
                json!({"Results": [{"Products": [
                    {"ProductId": "AAA", "Title": "Alpha"},
                    {"ProductId": "BBB", "Title": "Bravo"}
                ]}]}),
            ),
            (
                200,
                json!({"Products": {
                    "AAA": product("AAA", "Alpha", true),
                    "BBB": product("BBB", "Bravo", false)
                }}),
            ),
        ],
        |index, request| {
            if index == 0 {
                assert!(request.contains("productFamilyNames=Games"));
                assert!(request.contains("query=alpha"));
            }
        },
    );
    let data_dir = tempfile::tempdir().unwrap();
    let service = XboxService::with_origins(data_dir.path(), &origin, test_client());
    let found = service.search(&json!({"query": "alpha"})).unwrap();
    let titles = found["titles"].as_array().unwrap();
    assert_eq!(titles.len(), 1);
    assert_eq!(titles[0]["productId"], "AAA");
    drop(worker);
}

#[test]
fn launch_descriptor_points_at_the_player_route() {
    let title = catalog::parse_title(
        "9P8LR42PTRGJ",
        &product("9P8LR42PTRGJ", "Halo Infinite", true),
    )
    .unwrap();
    let settings = XboxSettings::default();
    let descriptor = launch::describe(&title, &settings).unwrap();
    assert_eq!(
        descriptor["url"],
        "https://play.xbox.com/play/games/haloinfinite/9P8LR42PTRGJ"
    );
    assert_eq!(descriptor["origin"], "https://play.xbox.com");
    assert_eq!(descriptor["target"], "embedded");
    assert_eq!(descriptor["flags"]["guideButtonRemap"], true);
    assert!(launch::player_url("../evil", "slug").is_err());
    assert!(launch::player_url("", "slug").is_err());
    assert_eq!(
        launch::player_url("9p8lr42ptrgj", "").unwrap(),
        "https://play.xbox.com/play/games/game/9P8LR42PTRGJ"
    );
}

#[test]
fn launch_reads_the_stored_settings_target() {
    let (origin, worker) = mock_requests(
        vec![(
            200,
            json!({"Products": {"AAA": product("AAA", "Alpha", true)}}),
        )],
        |_, request| assert!(request.contains("\"Products\":[\"AAA\"]")),
    );
    let data_dir = tempfile::tempdir().unwrap();
    let service = XboxService::with_origins(data_dir.path(), &origin, test_client());
    service
        .update_settings(&json!({"settings": {"launchTarget": "browser"}}))
        .unwrap();
    let launched = service.launch(&json!({"productId": "AAA"})).unwrap();
    assert_eq!(launched["launch"]["target"], "browser");
    drop(worker);
}

#[test]
fn catalog_errors_distinguish_offline_from_missing_titles() {
    let offline = normalize_catalog_error(ServiceError {
        code: "network_error",
        message: "dns failure".into(),
    });
    assert_eq!(offline.code, "xbox_catalog_offline");
    let missing = normalize_catalog_error(ServiceError {
        code: "xbox_catalog_empty",
        message: "no games".into(),
    });
    assert_eq!(missing.code, "xbox_catalog_empty");
}

// Live contract check. Ignored by default so CI never depends on Xbox being
// reachable; run with `--ignored` when changing the catalog endpoints.
#[test]
#[ignore = "requires live Xbox catalog access"]
fn live_catalog_returns_cloud_titles() {
    let data_dir = tempfile::tempdir().unwrap();
    let service = XboxService::new(data_dir.path()).unwrap();
    let page = service
        .gallery(&json!({"gallery": "most-popular", "pageSize": 4}))
        .unwrap();
    let titles = page["titles"].as_array().unwrap();
    assert!(!titles.is_empty(), "the live catalog returned no titles");
    assert!(page["total"].as_u64().unwrap_or(0) >= titles.len() as u64);
    for title in titles {
        assert!(!title["productId"].as_str().unwrap_or("").is_empty());
        assert!(!title["title"].as_str().unwrap_or("").is_empty());
        assert!(
            title["art"]["poster"]
                .as_str()
                .unwrap_or("")
                .starts_with("https://")
        );
        assert_eq!(title["cloudPlayable"], true);
    }
    let launched = service
        .launch(&json!({"productId": titles[0]["productId"].as_str().unwrap()}))
        .unwrap();
    assert!(
        launched["launch"]["url"]
            .as_str()
            .unwrap()
            .starts_with("https://play.xbox.com/play/games/")
    );

    let found = service.search(&json!({"query": "halo"})).unwrap();
    assert!(
        !found["titles"].as_array().unwrap().is_empty(),
        "search returned no cloud titles"
    );
}
