(ns shiftlefter.browser.address-report-live-e2e-test
  "sl-u4nl — what a real Chrome reports as its address, on both backends,
   for addresses java.net.URI refuses, and that url-match reads every one.

   The address a browser reports is already parsed and serialized by the
   WHATWG URL Standard. url-match percent-encodes only what that leaves raw
   and java.net.URI refuses (`url-match/uri-rejected-raw`, the spec text
   cited there). This test pins the other half: the strings Chrome actually
   reports (measured 2026-11-22, Chrome 158, both backends identical).

   One divergence from the spec, recorded here as Tower asked (spec-only
   sets, not widened): in the PATH Chrome encodes `|` as %7C, though the
   path percent-encode set (§1.3) does not list it. `[` and `]` stay raw,
   as the spec says. The divergence is in the safe direction — the spec
   set's `|` is simply never needed for a Chrome path.

   Gates: SHIFTLEFTER_LIVE_WEBDRIVER=1 and SHIFTLEFTER_LIVE_PLAYWRIGHT=1.
   Headless. The pages are served by a handler in this file."
  (:require [clojure.test :refer [deftest is testing]]
            [shiftlefter.adapters.etaoin :as eta-adapter]
            [shiftlefter.adapters.playwright :as pw-adapter]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.browser.url-match :as um]
            [shiftlefter.demo.fixture.server :as srv]
            [shiftlefter.examples.e2e-helpers :as h]))

(def ^:private reported
  "Opened → what get-url reports after the origin (both backends). The
   first six are the sitting's crafted addresses; the rest close the
   component sets."
  [["/feed?q=a|b{c}^d"  "/feed?q=a|b{c}^d"]          ; the Warden's A09: raw in the query
   ["/p%zz?x=%zz"       "/p%zz?x=%zz"]               ; a bad % kept everywhere
   ["/p%41"             "/p%41"]                     ; a valid escape left alone
   ["/café?q=é" "/caf%C3%A9?q=%C3%A9"]     ; non-ASCII always encoded
   ["/a|b[c]"           "/a%7Cb[c]"]                 ; Chrome's path | (the divergence)
   ["/f#x|y{z}^w"       "/f#x|y{z}^w"]               ; raw in the fragment
   ["/p%4"              "/p%4"]
   ["/a^b`c{d}"         "/a%5Eb%60c%7Bd%7D"]         ; the path set
   ["/q?x=a\\b`c[d]"    "/q?x=a\\b`c[d]"]            ; \ and ` raw in the query
   ["/s?x=it's\"q\""    "/s?x=it%27s%22q%22"]        ; the special-query set
   ["/f#a#b"            "/f#a#b"]                    ; a second # raw in the fragment
   ["/sp ace?q=a b"     "/sp%20ace?q=a%20b"]])

(defn- handler [_]
  {:status 200 :headers {"Content-Type" "text/html; charset=utf-8"}
   :body "<!doctype html><html><body><p>ok</p></body></html>"})

(defn- pins [create close]
  (let [{:keys [server port]} (srv/start-server handler)
        origin (str "http://127.0.0.1:" port)]
    (try
      (let [cap (:ok (create {:headless true}))]
        (try
          (doseq [[opened expected] reported]
            (testing opened
              (bp/open-to! (:browser cap) (str origin opened))
              (let [got (str (bp/get-url (:browser cap)))]
                (is (= (str origin expected) got) "what Chrome reports")
                (is (:ok (um/parse-url got)) "url-match reads it")
                (is (nil? (um/region-match (str origin expected) got)) "on its own address"))))
          (finally (close cap))))
      (finally (srv/stop-server server)))))

(deftest ^:e2e chrome-reports-these-addresses-on-webdriver
  (if h/live?
    (pins eta-adapter/create-browser eta-adapter/close-browser)
    (is true "skipped: SHIFTLEFTER_LIVE_WEBDRIVER not set")))

(deftest ^:e2e chrome-reports-these-addresses-on-playwright
  (if h/live-playwright?
    (pins pw-adapter/create-browser pw-adapter/close-browser)
    (is true "skipped: SHIFTLEFTER_LIVE_PLAYWRIGHT not set")))
