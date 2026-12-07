(ns shiftlefter.adapters.playwright
  "Playwright adapter for the adapter registry.

   Provides factory and cleanup functions for browser capabilities
   using the Playwright Java library.

   ## Lazy Loading

   This adapter uses dynamic `require` and `resolve` so it compiles
   without Playwright on the classpath. If Playwright is missing at
   runtime, `create-browser` returns a clear error.

   ## Factory

   `create-browser` creates a new browser instance from config.
   Returns the PlaywrightBrowser implementing IBrowser protocol.

   ## Cleanup

   `close-browser` closes the browser and releases Playwright resources.

   ## Capture (sl-sehc, sl-lam0)

   `capture-screenshot`, `capture-page-source` and `capture-console` are the
   adapter's registry-contributed capture kinds, resolved through the same
   lazy boundary. The first two pull from the browser at capture time.
   `capture-console` cannot — Playwright has no browser-side log; a console
   message is a listener event — so the browser namespace attaches
   listeners at session birth and this drains the buffer they fill."
  (:require [clojure.string :as str]
            [shiftlefter.browser.errors :as errors]))

;; -----------------------------------------------------------------------------
;; Factory
;; -----------------------------------------------------------------------------

;; DECISION (sl-x7ec, 2026-08-01): no automation-hygiene prefs here — parity
;; with the etaoin defaults (sl-0fco: breach popup, save-password bubble,
;; autofill offers) holds BY CONSTRUCTION. Every session this adapter creates
;; goes launch() -> newContext() -> newPage(): Playwright browser contexts on
;; Chromium are off-the-record profiles, and OTR profiles have no password
;; store — the popup machinery isn't suppressed, the profile it needs doesn't
;; exist. This covers the bundled Chromium AND :channel-driven branded
;; Chrome/Edge (the context model, not the binary, is what matters; the
;; unbranded build additionally lacks the leak-detection API keys). Playwright's
;; own default switches do NOT disable this machinery — verified against the
;; driver-bundle's chromiumSwitches.js — so porting the prefs as launch args
;; would be dead code teaching a false load-bearing story, and accepting
;; :adapter-opts :prefs here would be a silently-ignored lie. Neither ships.
;;
;; REOPENED, shape (a), by sl-3j7c: `attach-costume` below connects over
;; CDP to a costume's already-running Chrome — a real profile, NOT
;; off-the-record. Hygiene responsibility sits with whoever SPAWNED that
;; profile (the wardrobe's own launch, chrome/build-chrome-args); the
;; Playwright attacher inherits, it does not configure. Shape (b),
;; launchPersistentContext(userDataDir), would make the prefs this
;; adapter's problem; it is not built.
;; User-facing story: docs/INSTALL-TIERS.md § Backend differences.

(defn- checked-members
  "The interface's `:members` mode, checked (sl-74hq): `:current` (the
   default) or `:found`, read from the interface's `:config` and never
   from `:adapter-opts` (a `:members` there is refused, not merged over
   the checked value). Config loading refuses both at planning
   (`config/validate-playwright-members`); this is the same rule for a
   caller that never loaded a config — the REPL's hand-built config — on
   BOTH entry points, create and costume attach. Throws
   `:adapter/invalid-config`."
  [config]
  (require 'shiftlefter.webdriver.playwright.browser)
  (when (contains? (get config :adapter-opts) :members)
    (throw (ex-info (str ":members is not read from :adapter-opts — it goes under the"
                         " interface's :config, e.g. {:members :found}")
                    {:type :adapter/invalid-config :adapter :playwright
                     :key :members :value (get-in config [:adapter-opts :members])})))
  (let [members (get config :members
                     @(resolve 'shiftlefter.webdriver.playwright.browser/default-members))]
    (when-not (contains? #{:found :current} members)
      (throw (ex-info (str "Unknown :members value " (pr-str members)
                           " — must be :current (default) or :found"
                           (when (= :fast members) " (0.5.7's :fast is now :found)"))
                      {:type :adapter/invalid-config
                       :adapter :playwright
                       :key :members
                       :value members})))
    members))

(def launch-only-adapter-opts
  "The :adapter-opts keys that describe a LAUNCH and so mean nothing next
   to :cdp-endpoint (sl-xh38) — all three this adapter reads."
  #{:browser-type :channel :headless})

(defn attach-conflicts
  "The launch settings in `config` that mean nothing on an attach (sl-xh38),
   as paths under the interface's :config, in a fixed order: `[:headless]`
   and each `[:adapter-opts k]` of `launch-only-adapter-opts`. Empty when
   the config has no :cdp-endpoint. Config loading refuses them at planning
   (`config/validate-playwright-cdp-endpoint`); `attach-to-endpoint` is the
   same rule for a caller that never loaded a config. Pure."
  [config]
  (if-not (and (map? config) (contains? config :cdp-endpoint))
    []
    (let [opts (:adapter-opts config)]
      (into (if (contains? config :headless) [[:headless]] [])
            (for [k (sort launch-only-adapter-opts)
                  :when (and (map? opts) (contains? opts k))]
              [:adapter-opts k])))))

(defn- attach-to-endpoint
  "`create-browser` for a config with :cdp-endpoint (sl-xh38): connect to
   the running browser instead of launching one. Throws
   `:adapter/invalid-config` for a non-string endpoint or a launch setting
   beside it, before any connection; a failed connect throws one line that
   names the endpoint. Returns {:ok {:browser PlaywrightBrowser}}."
  [config]
  (let [endpoint (:cdp-endpoint config)
        members (checked-members config)
        conflicts (attach-conflicts config)
        connect-fn (resolve 'shiftlefter.webdriver.playwright.browser/connect-playwright-over-cdp)]
    (when-not (string? endpoint)
      (throw (ex-info (str ":cdp-endpoint must be a string like \"http://127.0.0.1:9222\", got: "
                           (pr-str endpoint))
                      {:type :adapter/invalid-config :adapter :playwright
                       :key :cdp-endpoint :value endpoint})))
    (when (seq conflicts)
      (throw (ex-info (str (str/join ", " (map #(str/join " " (map pr-str %)) conflicts))
                           " mean" (when (= 1 (count conflicts)) "s")
                           " nothing next to :cdp-endpoint — the app is already running;"
                           " remove " (if (= 1 (count conflicts)) "it" "them"))
                      {:type :adapter/invalid-config :adapter :playwright
                       :key :cdp-endpoint :conflicts conflicts})))
    (try
      {:ok {:browser (connect-fn {:endpoint endpoint :members members
                                  ;; sl-9cjbd: an app has several windows
                                  :choose-window? true
                                  ;; sl-h1qit: the app keeps its own colors
                                  :as-it-is? true})}}
      (catch ClassNotFoundException e (throw e))
      (catch Exception e
        (throw (ex-info (str "Playwright could not attach to " endpoint ": "
                             (first (str/split-lines (str (ex-message e))))
                             " — is the app running with --remote-debugging-port?")
                        {:type :adapter/attach-failed :adapter :playwright
                         :endpoint endpoint}
                        e))))))

(defn create-browser
  "Create a new Playwright browser instance from configuration.

   Config options:
   - :headless — if true, run headless (default: true)
   - :members — what a nested-collection member is (sl-tnx, sl-x7rw):
     :current (default; whatever is at that address now, looked up again
     at each use) or :found (the node that was found); see
     docs/INSTALL-TIERS.md § Backend differences. Playwright meaning only —
     on the etaoin backend a member is always the node found.
   - :adapter-opts — read for exactly three keys (sl-0jjj; planning refuses
     any other, `registry/::playwright-adapter-opts`):
     - :browser-type — :chromium (default), :firefox, or :webkit
     - :channel — an installed Chromium build (\"chrome\", \"msedge\")
     - :headless — overrides the interface's :headless
   - :cdp-endpoint — attach instead of launch (sl-xh38): the CDP address of
     a Chromium or an Electron app that is already running, e.g.
     \"http://127.0.0.1:9222\". Connects through connectOverCDP on the
     browser's default context; `close-browser` then only disconnects, and
     the app keeps running. :headless and the three :adapter-opts keys mean
     nothing on an attach and are refused with it (`attach-conflicts`).

   Returns:
   - Success: {:ok {:browser PlaywrightBrowser}}
   - Error: {:error {:type :adapter/create-failed ...}}

   Requires `com.microsoft.playwright/playwright` on the classpath.
   Returns a clear error if the dependency is missing.

   Examples:
   ```clojure
   (create-browser {:headless true})
   ;; => {:ok {:browser #PlaywrightBrowser{...}}}

   (create-browser {:headless false
                    :adapter-opts {:browser-type :firefox}})
   ;; => {:ok {:browser #PlaywrightBrowser{...}}}
   ```"
  [config]
  (try
    (require 'shiftlefter.webdriver.playwright.browser)
    (if (contains? config :cdp-endpoint)
      (attach-to-endpoint config)
      (let [members (checked-members config)
            launch-fn (resolve 'shiftlefter.webdriver.playwright.browser/launch-playwright-browser)
            headless? (get config :headless true)
            adapter-opts (get config :adapter-opts {})
            opts (merge {:headless headless? :members members} adapter-opts)
            _ (when-let [channel (:channel opts)]
                ;; sl-3lq4: a channel is a Chromium build ("chrome",
                ;; "msedge", "chrome-beta", ...); Playwright reads it only
                ;; for Chromium.
                (when-not (and (string? channel) (= :chromium (get opts :browser-type :chromium)))
                  (throw (ex-info (str ":adapter-opts :channel " (pr-str channel)
                                       " needs a string (\"chrome\", \"msedge\", ...) and the"
                                       " :chromium browser type (got " (pr-str (get opts :browser-type :chromium)) ")")
                                  {:type :adapter/invalid-config
                                   :adapter :playwright
                                   :key :channel
                                   :value channel}))))
            browser (launch-fn opts)]
        {:ok {:browser browser}}))
    (catch ClassNotFoundException _
      {:error {:type :adapter/dependency-missing
               :adapter :playwright
               :message "Playwright is not on the classpath. Add com.microsoft.playwright/playwright to your deps.edn."
               :config config}})
    (catch Exception e
      {:error {:type :adapter/create-failed
               :adapter :playwright
               :message (ex-message e)
               :config config}})))

;; -----------------------------------------------------------------------------
;; Costume attach (sl-3j7c)
;; -----------------------------------------------------------------------------

(defn attach-costume
  "Wear a costume: attach Playwright to the costume's already-running
   Chrome on `port` through connectOverCDP, on the browser's DEFAULT
   context (the profile the person logged into), the registry's
   `:costume-attach` for this adapter (sl-3j7c, answers sl-bbqb).

   Reads `:members` off the interface's config as `create-browser` does.
   The costume runs on the person's installed Chrome, not on Playwright's
   own Chromium; no version gap is refused (doctor's
   :playwright-chrome-drift warns outside the measured range).

   Returns {:ok {:browser PlaywrightBrowser :release (fn []) :alive? (fn [])
   :dead-connection? (fn [ex browser])}} or {:error {:type :adapter/costume-attach-failed
   | :adapter/dependency-missing ...}}. `:release` disconnects only: the
   costume's Chrome and its pages keep running (measured)."
  [config port]
  (try
    (require 'shiftlefter.webdriver.playwright.browser)
    (let [members (checked-members config)
          connect-fn (resolve 'shiftlefter.webdriver.playwright.browser/connect-playwright-over-cdp)
          close-fn (resolve 'shiftlefter.webdriver.playwright.browser/close-playwright-browser)
          connected-fn (resolve 'shiftlefter.webdriver.playwright.browser/costume-connected?)
          dead-fn (resolve 'shiftlefter.webdriver.playwright.browser/dead-connection?)
          browser (connect-fn {:endpoint (str "http://127.0.0.1:" port) :members members})]
      {:ok {:browser browser
            :release #(close-fn browser)
            :alive? #(connected-fn browser)
            :dead-connection? dead-fn}})
    (catch ClassNotFoundException _
      {:error {:type :adapter/dependency-missing
               :adapter :playwright
               :message "Playwright is not on the classpath. Add com.microsoft.playwright/playwright to your deps.edn."}})
    (catch Exception e
      {:error {:type :adapter/costume-attach-failed
               :adapter :playwright
               :message (str "Playwright could not attach to the costume's Chrome on port "
                             port ": " (first (str/split-lines (str (ex-message e)))))
               :data {:port port}}})))

;; -----------------------------------------------------------------------------
;; Cleanup
;; -----------------------------------------------------------------------------

(defn close-browser
  "Close the Playwright browser and release resources.

   Takes the UNWRAPPED capability map — the value under `:ok` in
   `create-browser`'s return, NOT the wrapped `{:ok {...}}` result itself.
   A capability without `:browser` is an error, not a silent success —
   same wrong-shape hardening as the etaoin adapter (sl-9vag).

   Returns:
   - Success: {:ok :closed}
   - Error: {:error {:type :adapter/cleanup-failed ...}}

   Examples:
   ```clojure
   (close-browser (:ok (create-browser {:headless true})))
   ;; => {:ok :closed}
   ```"
  [capability]
  (if-let [browser (:browser capability)]
    (try
      (require 'shiftlefter.webdriver.playwright.browser)
      (let [close-fn (resolve 'shiftlefter.webdriver.playwright.browser/close-playwright-browser)]
        (close-fn browser)
        {:ok :closed})
      (catch Exception e
        ;; sl-u5gg: the cleanup route is a boundary too — compose the one
        ;; line; the full Playwright message (call log) rides under :raw.
        (let [e' (if (errors/driver-exception? e) (errors/driver-failure e :quit nil) e)]
          {:error (cond-> {:type :adapter/cleanup-failed
                           :adapter :playwright
                           :message (ex-message e')}
                    (:raw (ex-data e')) (assoc :raw (:raw (ex-data e'))))})))
    {:error {:type :adapter/cleanup-failed
             :adapter :playwright
             :message (str "No :browser in capability — nothing was closed. "
                           "Pass the unwrapped map (the value under :ok of "
                           "create-browser's return), not the wrapped {:ok {...}} result.")}}))

;; -----------------------------------------------------------------------------
;; Capture (sl-sehc)
;; -----------------------------------------------------------------------------

(defn- require-browser
  "The PlaywrightBrowser from a capture request's handle, or throw (a
   handle without the browser is a capture infrastructure failure — D4
   converts the throw to a capture-attributed error)."
  [{:keys [handle]}]
  (or (:browser handle)
      (throw (ex-info "no :browser in capture handle"
                      {:type :capture/no-browser}))))

(defn capture-screenshot
  "PNG screenshot of the current page, as bytes. Resolved through the
   lazy-load boundary like create-browser — capture only ever runs after
   the factory succeeded, so the require is a cache hit."
  [req]
  (let [browser (require-browser req)
        _ (require 'shiftlefter.webdriver.playwright.browser)
        shot-fn (resolve 'shiftlefter.webdriver.playwright.browser/screenshot-bytes)
        data ^bytes (shot-fn browser)]
    (when-not (and data (pos? (alength data)))
      (throw (ex-info "empty screenshot response" {:type :capture/empty-screenshot})))
    {:data data
     :media-type "image/png"
     :ext "png"}))

(defn capture-page-source
  "The current page's full HTML source."
  [req]
  (let [browser (require-browser req)
        _ (require 'shiftlefter.webdriver.playwright.browser)
        content-fn (resolve 'shiftlefter.webdriver.playwright.browser/page-content)]
    {:data (content-fn browser)
     :media-type "text/html"
     :ext "html"}))

;; --- :console (sl-lam0) ------------------------------------------------------

(def ^:private console-levels
  "Playwright's message types → the level words the WebDriver capture
   writes, where one exists. Any other type (trace, table, assert, …) is
   written as itself, upper-cased."
  {"log" "INFO" "info" "INFO" "warning" "WARNING" "error" "SEVERE" "debug" "DEBUG"})

(defn format-console
  "The captured file's text, or nil when there is nothing to say. One entry
   per message, `LEVEL source where text`, the WebDriver capture's shape
   (`console-api` for a console call). An uncaught page exception is marked
   by its own source, `page-error`. When the buffer overflowed, the FIRST
   line says how many messages are missing. Pure."
  [{:keys [entries dropped cap]}]
  (when (or (seq entries) (pos? (or dropped 0)))
    (str/join
     "\n"
     (concat
      (when (pos? (or dropped 0))
        [(str "DROPPED " dropped " earlier message(s): the buffer keeps the newest " cap)])
      (for [{:keys [kind level location text]} entries]
        (if (= :page-error kind)
          (str "SEVERE page-error " text)
          (str (get console-levels level (str/upper-case (str level)))
               " console-api " location " " text)))))))

(defn capture-console
  "What the browser's console and page-error listeners have heard since
   the last capture. DESTRUCTIVE like the WebDriver drain — each call
   returns exactly the lines since the previous one — but it empties OUR
   buffer (capped by us, listening since the session began), where
   WebDriver empties the browser's. Nothing heard → nil (no file, no ref)."
  [req]
  (let [browser (require-browser req)
        _ (require 'shiftlefter.webdriver.playwright.browser)
        drain-fn (resolve 'shiftlefter.webdriver.playwright.browser/drain-console!)]
    (when-let [text (format-console (drain-fn browser))]
      {:data text
       :media-type "text/plain"
       :ext "log"})))
