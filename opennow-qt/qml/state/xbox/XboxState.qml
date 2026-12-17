pragma ComponentBehavior: Bound

import QtQuick

// Xbox Cloud Gaming state for the desktop shell.
//
// Owns the catalog paging, the Microsoft device sign-in, and the launch
// descriptor request. Every answer is validated before it reaches a page: the
// core is the only owner of tokens, and the shell only ever sees public data.
QtObject {
    id: root

    required property var coreClient
    /// The shell sets this from the core handshake; requests are pointless
    /// before the core answers, and a failed one would leave the page empty.
    property bool ready: true

    property var galleries: []
    property string gallery: "most-popular"
    property var titles: []
    property int page: 0
    property int total: 0
    property bool hasMore: false
    property bool loading: false
    property bool loadingMore: false
    property string catalogError: ""
    readonly property bool catalogReady: titles.length > 0 && catalogError === ""

    property var selectedTitle: null
    property bool detailLoading: false
    property string detailError: ""

    property var settings: ({})
    property bool settingsLoaded: false
    property string settingsError: ""

    property var account: ({signedIn: false})
    property var signIn: ({})
    property string signInState: "idle"
    property string signInError: ""
    readonly property bool signedIn: Boolean(account && account.signedIn === true)

    property string searchQuery: ""
    property var searchResults: []
    property bool searching: false
    property string searchError: ""

    signal launchReady(var launch)
    signal accountUpdated(var account)

    readonly property int pageSize: 24

    property var pending: ({})
    property string galleryRequestId: ""
    property string detailRequestId: ""
    property string settingsRequestId: ""
    property string accountRequestId: ""
    property string signInRequestId: ""
    property string searchRequestId: ""
    property string launchRequestId: ""

    function track(requestId, kind) {
        if (!requestId)
            return
        const map = Object.assign({}, root.pending)
        map[requestId] = kind
        root.pending = map
    }

    function untrack(requestId) {
        const map = Object.assign({}, root.pending)
        delete map[requestId]
        root.pending = map
    }

    function kindFor(requestId) {
        return root.pending[requestId] || ""
    }

    function request(method, params, kind, timeout) {
        const id = root.coreClient.request(method, params || {}, timeout || 25000)
        if (id)
            root.track(id, kind)
        return id
    }

    function loadGalleries() {
        root.request("xbox.galleries.list", {}, "galleries", 15000)
    }

    function loadGallery(key, reset) {
        if (root.loading)
            return
        const next = reset === true ? 0 : root.page + 1
        if (!reset && !root.hasMore)
            return
        if (reset === true) {
            root.page = 0
            root.titles = []
            root.hasMore = false
        }
        root.gallery = String(key || root.gallery || "most-popular")
        root.loading = reset === true || root.titles.length === 0
        root.loadingMore = !root.loading
        root.catalogError = ""
        root.galleryRequestId = root.request("xbox.catalog.gallery", {
            gallery: root.gallery,
            page: next,
            pageSize: root.pageSize
        }, "gallery")
    }

    function loadMore() {
        if (root.loading || root.loadingMore || !root.hasMore)
            return
        root.loadingMore = true
        root.galleryRequestId = root.request("xbox.catalog.gallery", {
            gallery: root.gallery,
            page: root.page + 1,
            pageSize: root.pageSize
        }, "more")
    }

    function openTitle(productId) {
        const id = String(productId || "")
        if (!id)
            return
        root.detailLoading = true
        root.detailError = ""
        root.selectedTitle = ({productId: id, title: qsTr("Loading…")})
        root.detailRequestId = root.request("xbox.catalog.title", {productId: id}, "detail", 20000)
    }

    function closeTitle() {
        root.selectedTitle = null
        root.detailError = ""
        root.detailLoading = false
        if (root.detailRequestId) {
            root.coreClient.cancel(root.detailRequestId)
            root.untrack(root.detailRequestId)
            root.detailRequestId = ""
        }
    }

    function launchTitle(productId) {
        const id = String(productId || "")
        if (!id)
            return
        root.launchRequestId = root.request("xbox.launch.describe", {productId: id}, "launch", 20000)
    }

    function search(query) {
        const text = String(query || "").trim()
        root.searchQuery = text
        if (root.searchRequestId) {
            root.coreClient.cancel(root.searchRequestId)
            root.untrack(root.searchRequestId)
            root.searchRequestId = ""
        }
        if (!text) {
            root.searchResults = []
            root.searching = false
            root.searchError = ""
            return
        }
        root.searching = true
        root.searchError = ""
        root.searchRequestId = root.request("xbox.catalog.search", {query: text}, "search", 20000)
    }

    function loadSettings() {
        root.settingsRequestId = root.request("xbox.settings.get", {}, "settings", 15000)
    }

    function updateSetting(key, value) {
        root.settingsError = ""
        const patch = {}
        patch[String(key)] = value
        root.request("xbox.settings.set", {settings: patch}, "settings-write", 15000)
    }

    function loadAccount() {
        root.accountRequestId = root.request("xbox.auth.session", {}, "account", 15000)
    }

    function startSignIn() {
        if (root.signInState === "pending")
            return
        root.signInState = "starting"
        root.signInError = ""
        root.signIn = ({})
        root.signInRequestId = root.request("xbox.auth.start", {}, "sign-in-start", 25000)
    }

    function pollSignIn() {
        if (root.signInState !== "pending")
            return
        root.signInRequestId = root.request("xbox.auth.poll", {}, "sign-in-poll", 25000)
    }

    function cancelSignIn() {
        if (root.signInRequestId) {
            root.coreClient.cancel(root.signInRequestId)
            root.untrack(root.signInRequestId)
            root.signInRequestId = ""
        }
        root.signInTimer.stop()
        root.signInState = "idle"
        root.signIn = ({})
        root.request("xbox.auth.cancel", {}, "sign-in-cancel", 10000)
    }

    function signOut() {
        root.signInTimer.stop()
        root.signInState = "idle"
        root.signIn = ({})
        root.request("xbox.auth.signOut", {}, "sign-out", 15000)
    }

    function refreshAccount() {
        root.request("xbox.auth.refresh", {}, "account-refresh", 25000)
    }

    onSignInStateChanged: if (signInState !== "pending")
        signInTimer.stop()

    property Timer signInTimer: Timer {
        interval: 5000
        repeat: false
        onTriggered: root.pollSignIn()
    }

    property Connections responses: Connections {
        target: root.coreClient

        function onResponseReceived(requestId, result) {
            const kind = root.kindFor(requestId)
            if (!kind)
                return
            root.untrack(requestId)
            const value = result || ({})

            if (kind === "galleries") {
                root.galleries = value.galleries || []
                if (!root.titles.length)
                    root.loadGallery(root.gallery, true)
            } else if (kind === "gallery" || kind === "more") {
                const incoming = value.titles || []
                if (kind === "more")
                    root.titles = root.titles.concat(incoming)
                else
                    root.titles = incoming
                root.total = Number(value.total || 0)
                root.page = Number(value.page || 0)
                root.hasMore = value.hasMore === true
                root.loading = false
                root.loadingMore = false
            } else if (kind === "detail") {
                root.detailLoading = false
                root.detailError = ""
                root.selectedTitle = value.title || null
            } else if (kind === "search") {
                root.searching = false
                root.searchResults = value.titles || []
            } else if (kind === "settings") {
                root.settingsLoaded = true
                root.settings = value.settings || {}
            } else if (kind === "settings-write") {
                root.settings = value.settings || root.settings
            } else if (kind === "account") {
                root.account = value
                root.accountUpdated(value)
            } else if (kind === "account-refresh") {
                root.account = value.account || ({signedIn: false})
                root.accountUpdated(root.account)
            } else if (kind === "sign-in-start") {
                root.signIn = value.signIn || ({})
                root.signInState = "pending"
                root.schedulePoll(Number(value.signIn && value.signIn.intervalSeconds || 5))
            } else if (kind === "sign-in-poll") {
                if (value.status === "signed-in") {
                    root.signInState = "done"
                    root.signInTimer.stop()
                    root.account = value.account || ({signedIn: true})
                    root.accountUpdated(root.account)
                } else {
                    root.signIn = value.signIn || root.signIn
                    root.signInState = "pending"
                    root.schedulePoll(Math.max(1, Math.round(Number(value.retryAfterMs || 5000) / 1000)))
                }
            } else if (kind === "sign-out") {
                root.account = ({signedIn: false})
                root.accountUpdated(root.account)
            } else if (kind === "launch") {
                if (value.launch)
                    root.launchReady(value.launch)
            }
        }

        function onRequestFailed(requestId, code, message) {
            const kind = root.kindFor(requestId)
            if (!kind)
                return
            root.untrack(requestId)
            const text = String(message || code || "")
            if (kind === "gallery" || kind === "more") {
                root.loading = false
                root.loadingMore = false
                root.catalogError = text
            } else if (kind === "detail") {
                root.detailLoading = false
                root.detailError = text
            } else if (kind === "search") {
                root.searching = false
                root.searchError = text
                root.searchResults = []
            } else if (kind === "settings" || kind === "settings-write") {
                root.settingsError = text
            } else if (kind === "sign-in-start" || kind === "sign-in-poll") {
                root.signInTimer.stop()
                root.signInState = "error"
                root.signInError = text
            } else if (kind === "account-refresh") {
                root.account = ({signedIn: false})
                root.accountUpdated(root.account)
            }
        }
    }

    function schedulePoll(seconds) {
        signInTimer.interval = Math.max(1000, Number(seconds || 5) * 1000)
        signInTimer.restart()
    }

    property bool initialized: false
    onReadyChanged: if (ready) initialize()

    // Restores the cheap state the page needs. The catalog and account reads
    // are independent so a signed-out shell still shows games, and the shell
    // owns this object, so the reads happen once per app session.
    function initialize() {
        if (root.initialized || !root.ready)
            return
        root.initialized = true
        root.loadGalleries()
        root.loadSettings()
        root.loadAccount()
    }
}
