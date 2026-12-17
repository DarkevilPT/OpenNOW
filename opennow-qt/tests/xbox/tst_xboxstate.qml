import QtQuick
import QtQuick.Controls
import QtTest

// Drives the Xbox state machine against a stub core client: no network, no
// tokens, and no dependency on the native core binary.
TestCase {
    id: test
    name: "XboxState"
    when: windowShown
    width: 1280
    height: 800

    Component {
        id: stubComponent
        QtObject {
            id: stub
            signal responseReceived(string requestId, var result)
            signal requestFailed(string requestId, string code, string message)
            property var calls: []
            property int counter: 0
            function request(method, params, timeout) {
                counter += 1
                const id = "req-" + counter
                calls.push({id: id, method: method, params: params || {}})
                return id
            }
            function cancel(requestId) {}
            function answer(id, result) { responseReceived(id, result) }
            function fail(id, code, message) { requestFailed(id, code || "failed", message || "") }
            function lastCall() { return calls.length > 0 ? calls[calls.length - 1] : null }
        }
    }

    property var stub: null
    property var state: null

    function loadState() {
        stub = stubComponent.createObject(test)
        state = Qt.createComponent("../../qml/state/xbox/XboxState.qml")
        verify(state.status === Component.Ready, "XboxState must compile: " + state.errorString())
        const created = state.createObject(test, {coreClient: stub})
        verify(created !== null, "XboxState must instantiate")
        return created
    }

    function cleanup() {
        if (state) {
            state.destroy()
            state = null
        }
        if (stub) {
            stub.destroy()
            stub = null
        }
    }

    function test_gallery_flow() {
        const model = loadState()
        model.loadGalleries()
        compare(stub.calls.length, 1)
        compare(stub.calls[0].method, "xbox.galleries.list")

        stub.answer(stub.calls[0].id, {galleries: [{key: "all-games", label: "All cloud games"}]})
        compare(model.galleries.length, 1)
        compare(model.galleries[0].key, "all-games")

        // The first gallery answer immediately opens the default shelf.
        compare(stub.calls.length, 2)
        compare(stub.calls[1].method, "xbox.catalog.gallery")
        compare(stub.calls[1].params.gallery, "most-popular")
        compare(stub.calls[1].params.page, 0)

        stub.answer(stub.calls[1].id, {
            gallery: "most-popular",
            total: 40,
            page: 0,
            hasMore: true,
            titles: [{productId: "AAA", title: "Alpha", art: {poster: "https://img/alpha"}}]
        })
        compare(model.titles.length, 1)
        compare(model.titles[0].title, "Alpha")
        compare(model.total, 40)
        compare(model.hasMore, true)
        compare(model.loading, false)

        model.loadMore()
        compare(stub.lastCall().params.page, 1)
        stub.answer(stub.lastCall().id, {
            page: 1,
            total: 40,
            hasMore: false,
            titles: [{productId: "BBB", title: "Bravo"}]
        })
        compare(model.titles.length, 2)
        compare(model.titles[1].title, "Bravo")
        compare(model.hasMore, false)
    }

    function test_gallery_failure_is_surfaced() {
        const model = loadState()
        model.loadGallery("touch", true)
        compare(model.loading, true)
        stub.fail(stub.lastCall().id, "xbox_catalog_offline", "The Xbox catalog is unreachable")
        compare(model.loading, false)
        compare(model.catalogError, "The Xbox catalog is unreachable")
        compare(model.titles.length, 0)
    }

    function test_device_sign_in_pending_then_signed_in() {
        const model = loadState()
        compare(model.signedIn, false)
        model.startSignIn()
        compare(stub.lastCall().method, "xbox.auth.start")

        stub.answer(stub.lastCall().id, {
            status: "pending",
            signIn: {userCode: "ABCD1234", verificationUri: "https://www.microsoft.com/link", intervalSeconds: 5}
        })
        compare(model.signInState, "pending")
        compare(model.signIn.userCode, "ABCD1234")
        compare(model.signIn.verificationUri, "https://www.microsoft.com/link")

        model.pollSignIn()
        compare(stub.lastCall().method, "xbox.auth.poll")
        stub.answer(stub.lastCall().id, {
            status: "signed-in",
            account: {signedIn: true, gamertag: "Fixture Fox", gamerscore: "1200", userId: "42"}
        })
        compare(model.signInState, "done")
        compare(model.signedIn, true)
        compare(model.account.gamertag, "Fixture Fox")
    }

    function test_sign_in_failure_stops_polling() {
        const model = loadState()
        model.startSignIn()
        stub.answer(stub.lastCall().id, {status: "pending", signIn: {userCode: "WXYZ"}})
        model.pollSignIn()
        stub.fail(stub.lastCall().id, "xbox_sign_in_expired", "The code expired")
        compare(model.signInState, "error")
        compare(model.signInError, "The code expired")
        // A failed sign-in never leaves the panel polling.
        const callsBefore = stub.calls.length
        model.pollSignIn()
        compare(stub.calls.length, callsBefore)
    }

    function test_search_and_clear() {
        const model = loadState()
        model.search("halo")
        compare(stub.lastCall().method, "xbox.catalog.search")
        compare(stub.lastCall().params.query, "halo")
        compare(model.searching, true)

        stub.answer(stub.lastCall().id, {query: "halo", titles: [{productId: "HALO", title: "Halo Infinite"}]})
        compare(model.searchResults.length, 1)
        compare(model.searching, false)

        model.search("")
        compare(model.searchResults.length, 0)
        compare(model.searchQuery, "")
    }

    function test_launch_descriptor_is_emitted() {
        const model = loadState()
        const spy = createTemporaryObject(spyComponent, test, {target: model, signalName: "launchReady"})
        model.launchTitle("AAA")
        compare(stub.lastCall().method, "xbox.launch.describe")
        stub.answer(stub.lastCall().id, {
            launch: {url: "https://play.xbox.com/play/games/alpha/AAA", target: "browser"}
        })
        compare(spy.count, 1)
        compare(spy.signalArguments[0][0].url, "https://play.xbox.com/play/games/alpha/AAA")
    }

    function test_unknown_answers_do_not_touch_state() {
        const model = loadState()
        model.loadGallery("most-popular", true)
        const before = model.titles.length
        stub.answer("unknown-id", {titles: [{title: "Should not appear"}]})
        compare(model.titles.length, before)
        stub.fail("unknown-id", "weird", "ignored")
        compare(model.catalogError, "")
    }

    function test_settings_round_trip() {
        const model = loadState()
        model.loadSettings()
        compare(stub.lastCall().method, "xbox.settings.get")
        stub.answer(stub.lastCall().id, {settings: {market: "GB", language: "en-GB", maxFps: 60}})
        compare(model.settings.market, "GB")
        compare(model.settingsLoaded, true)

        model.updateSetting("maxFps", 120)
        compare(stub.lastCall().method, "xbox.settings.set")
        compare(stub.lastCall().params.settings.maxFps, 120)
        stub.answer(stub.lastCall().id, {settings: {market: "GB", language: "en-GB", maxFps: 120}})
        compare(model.settings.maxFps, 120)
    }

    Component {
        id: spyComponent
        SignalSpy {}
    }
}
