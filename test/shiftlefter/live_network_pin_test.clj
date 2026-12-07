(ns shiftlefter.live-network-pin-test
  "Pin: no live-gated test under test/ fetches a third-party host (sl-1dx8).

   Twice now a third party changed under a live test: example.com dropped
   its <h1> and took out sl-8mfn's first live Playwright test, then the
   same page sat under two Playwright adapter tests and the Etaoin
   integration workflow test (sl-xwyp cleared one namespace, sl-1dx8 the
   other two). The live suites open the bundled fixture server
   (shiftlefter.demo.fixture.server) on loopback, or a data: URL — never
   the open internet. This namespace makes that a failing test, not a
   sweep somebody promises to have run.

   The rule is deliberately NARROW, so it can be honest:

   - A file is LIVE-GATED when its source names a SHIFTLEFTER_LIVE_* env
     var or tags a deftest ^:e2e / ^:integration. Files without a gate
     cannot reach the network from the bare suite, whatever URL strings
     they hold.
   - A FETCH is an open-to! / navigate! / go form whose URL argument is an
     http(s) string literal — written directly, or as the leading literal
     of a (str \"http…\" …) form. Nothing else counts: a URL inside step
     text, a URL fed to a parser, an email address, a data: URL, a URL
     computed from a fixture-url helper.
   - A fetch is THIRD-PARTY when its host (port stripped) is not loopback.

   A file fails the pin only when it is live-gated AND holds a third-party
   fetch. Cases this must NOT flag are named in `named-cases-test`."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]))

;; -----------------------------------------------------------------------------
;; The rule
;; -----------------------------------------------------------------------------

(def ^:private live-gate-re
  #"SHIFTLEFTER_LIVE_[A-Z_]+|\^:e2e\b|\^:integration\b")

(defn live-gated?
  "Does this source text run only behind a live gate?"
  [source]
  (boolean (re-find live-gate-re source)))

(def ^:private fetch-re
  ;; Matches an open-to! / navigate! / go form (any ns alias) whose URL
  ;; argument is a quoted http(s) literal, with or without a receiver
  ;; argument before it, and with or without a (str …) wrapper whose first
  ;; element is that literal. Spelled out in prose rather than as example
  ;; forms: this file names a live gate in its docstring, so an example
  ;; call in a comment would be flagged by the sweep — it was, once.
  #"\((?:[\w.-]+/)?(?:open-to!|navigate!?|go)\s+(?:[^\s()\"]+\s+)?(?:\(str\s+)?\"(https?://[^\"]*)\"")

(defn fetched-urls
  "Every http(s) literal that a browser-open form in `source` fetches."
  [source]
  (map second (re-seq fetch-re source)))

(def loopback-hosts
  "The hosts a live test may fetch: the bundled fixture server and any
   other local listener. Explicit on purpose; widen it here, with a reason."
  #{"127.0.0.1" "localhost" "[::1]" "0.0.0.0"})

(defn url-host
  "Host of an http(s) URL with the port stripped; nil when unparsable."
  [url]
  (some-> (re-find #"^https?://(\[[^\]]+\]|[^/:?#]+)" url) second))

(defn third-party-url?
  "Is this fetched URL's host something other than loopback?"
  [url]
  (not (contains? loopback-hosts (url-host url))))

(defn third-party-fetches
  "Third-party fetches in a live-gated source; empty for an ungated source."
  [source]
  (when (live-gated? source)
    (filter third-party-url? (fetched-urls source))))

;; -----------------------------------------------------------------------------
;; The sweep
;; -----------------------------------------------------------------------------

(def ^:private test-root (io/file "test"))

(defn- test-sources
  "Every .clj under test/, minus the vendored jsdom tree."
  []
  (->> (file-seq test-root)
       (filter #(and (.isFile ^java.io.File %)
                     (str/ends-with? (.getName ^java.io.File %) ".clj")
                     (not (str/includes? (.getPath ^java.io.File %) "node_modules"))))
       (sort-by #(.getPath ^java.io.File %))))

(defn offending-files
  "[[path [url …]] …] for every live-gated test file that fetches a third party."
  []
  (for [^java.io.File f (test-sources)
        :let [hits (seq (third-party-fetches (slurp f)))]
        :when hits]
    [(.getPath f) (vec hits)]))

;; -----------------------------------------------------------------------------
;; Tests
;; -----------------------------------------------------------------------------

(deftest named-cases-test
  (let [gated (fn [body] (str "(def live? (System/getenv \"SHIFTLEFTER_LIVE_WEBDRIVER\"))\n" body))]
    (testing "flagged: a live-gated file fetching a non-loopback host"
      (is (= ["https://example.com"]
             (third-party-fetches (gated "(bp/open-to! browser \"https://example.com\")"))))
      (is (= ["https://example.com/"]
             (third-party-fetches (gated "(eta/go driver (str \"https://example.com/\" path))"))))
      (is (= ["http://the-internet.herokuapp.com/login"]
             (third-party-fetches
              "(deftest ^:e2e t (open-to! b \"http://the-internet.herokuapp.com/login\"))"))))

    (testing "NOT flagged: the same call in an ungated file (a recording stub, as in browser/protocol_test and costume/browser_test)"
      (is (empty? (third-party-fetches "(bp/open-to! stub \"https://example.com\")")))
      (is (empty? (third-party-fetches "(-> b (bp/open-to! \"https://example.com\"))"))))

    (testing "NOT flagged: loopback, with or without a port, direct or via (str …)"
      (is (empty? (third-party-fetches (gated "(bp/open-to! browser \"http://127.0.0.1:9515/login\")"))))
      (is (empty? (third-party-fetches (gated "(eta/go driver (str \"http://localhost:\" port \"/login\"))"))))
      (is (empty? (third-party-fetches (gated "(bp/open-to! browser \"http://[::1]:8080/\")")))))

    (testing "NOT flagged: a URL computed from a fixture helper"
      (is (empty? (third-party-fetches (gated "(bp/open-to! browser (fixture-url \"/login\"))")))))

    (testing "NOT flagged: a data: URL"
      (is (empty? (third-party-fetches (gated "(bp/open-to! browser (str \"data:text/html,\" html))")))))

    (testing "NOT flagged: a URL in step text that a fake browser receives (stepdefs/browser_test)"
      (is (empty? (third-party-fetches
                   (gated "(invoke-step \":alice opens the browser to 'https://example.com'\" ctx)")))))

    (testing "NOT flagged: a URL handed to a parser, not a browser (browser/url_match_test, svo/validate_test)"
      (is (empty? (third-party-fetches (gated "(um/resolve-literal \"https://example.com/a/b?q=1\" \"http://h\")")))))

    (testing "NOT flagged: an email address"
      (is (empty? (third-party-fetches (gated "(bp/fill! b loc \"alice@example.com\")")))))))

(deftest url-host-test
  (is (= "example.com" (url-host "https://example.com")))
  (is (= "example.com" (url-host "https://example.com/path?q=1")))
  (is (= "localhost" (url-host "http://localhost:9090/feed")))
  (is (= "[::1]" (url-host "http://[::1]:8080/")))
  (is (nil? (url-host "data:text/html,<h1>x</h1>"))))

(deftest sweep-covers-the-live-suites-test
  (testing "the sweep sees the live-gated files it exists to police"
    (let [paths (set (map #(.getPath ^java.io.File %) (test-sources)))]
      (is (contains? paths "test/shiftlefter/adapters/playwright_test.clj"))
      (is (contains? paths "test/shiftlefter/integration/browser_smoke_test.clj"))
      (is (contains? paths "test/shiftlefter/webdriver/playwright/browser_test.clj")))))

(deftest no-live-gated-test-fetches-a-third-party-test
  (let [offenders (offending-files)]
    (is (empty? offenders)
        (str "Live-gated tests may only fetch loopback (the bundled fixture server) "
             "or a data: URL. Third-party fetches found:\n"
             (str/join "\n" (for [[path urls] offenders]
                              (str "  " path " -> " (str/join ", " urls))))))))
