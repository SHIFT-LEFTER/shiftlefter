(ns shiftlefter.adapters.registry
  "Adapter registry for capability management.

   Maps adapter names (like `:etaoin`) to factory/cleanup functions
   plus a declared `:provides` list of protocols the produced impl
   satisfies, enabling pluggable capability creation and bind-time
   capability gating.

   ## Registry Structure

   The entry shape is spec'd — `::adapter-entry` below is the single source
   of truth (sl-wntk), and custom registries installed via setup.clj are
   validated against it at the install boundary (`registry-problems`;
   runner-side error `:setup/invalid-adapter-registry`).

   An adapter entry has:
   - `:factory`      — function that takes config, returns capability
   - `:cleanup`      — function that takes capability, cleans up resources
   - `:impl-key`     — optional. When the factory wraps the protocol-bearing
                        impl inside a map (e.g. browser factories return
                        `{:ok {:browser <IBrowser> :etaoin-driver <driver>}}`),
                        `:impl-key` names the key holding the step-facing impl
                        (`:browser`). Provisioning extracts that value as the
                        capability `:impl` and keeps the whole factory result as
                        the `:cleanup-handle` (so cleanup still sees the driver).
                        Declaring `:impl-key` is also a promise that the extracted
                        value satisfies `:provides` — `check-extracted-impl`
                        enforces it at provision time (sl-091). Adapters whose
                        factory returns the impl directly (or a bundle the
                        interface consumes by convention, like SMS) omit it.
   - `:provides`     — vector of qualified protocol keywords the produced
                        impl satisfies (e.g.,
                        `[:shiftlefter.sms.protocol/ISMS
                          :shiftlefter.sms.protocol/ISMSInbound]`)
   - `:on-provision` — optional `(fn [ctx impl] -> ctx)` invoked after
                        `cap/assoc-capability` so adapters can seed
                        per-interface scenario state without the engine
                        knowing about each interface type. Engine surfaces
                        thrown exceptions as
                        `{:error {:type :adapter/on-provision-failed ...}}`.
   - `:capture`      — optional map of adapter-contributed capture kinds
                        (sl-3q9r): `{kind {:fn f :scenario-scoped? bool}}`.
                        `:fn` is `(fn [{:keys [handle]}])` where handle is
                        the capability's `(or :cleanup-handle :impl)`;
                        returns nil (nothing to capture — no file, no ref)
                        or `{:data <bytes-or-String> :media-type \"...\"
                        :ext \"...\"}` (+ optional `:excerpt`); may throw
                        (the engine converts it to a capture-attributed
                        failure, D4). The framework owns timing, file
                        writes, filenames, and ref construction — capture
                        fns only produce data. `:scenario-scoped?` marks
                        destructive drain kinds (console): under
                        :on-failure they fire once post-steps when red
                        rather than at the failing instant. A kind absent
                        from this map is a no-op for this adapter's
                        capabilities, never an error.
   - `:config-spec`  — optional spec name (sl-6q0n, was sl-djlc's
                        `:config-keys` set): an `s/keys` spec of the
                        interface `:config` this adapter's factory reads —
                        both the closed key set and each value's shape.
                        Any other key in that `:config` is a planning
                        error (`:config/unknown-interface-key`), and so is
                        a value its key's spec refuses
                        (`:config/invalid-interface-config`), instead of a
                        setting silently not applied. The framework adds
                        the keys it reads itself (`:base-url`). Absent =
                        that adapter's interfaces are not checked. Read at
                        PLANNING, from `default-registry`; an adapter name
                        a setup.clj group declares in `:adapters` is the
                        project's own and is not checked (sl-6q0n).

   The suite-load lint (sl-unz) consults `:provides` post-bind when a
   stepdef declares `:requires-protocols`; if any required protocol is
   absent, planning fails with `:stepdef/missing-capability` (one issue
   per stepdef, deduped across uses) so the test author sees the gap
   before any side effects.

   ## Usage

   ```clojure
   ;; Get adapter by name
   (get-adapter :etaoin)
   ;; => {:factory #'shiftlefter.adapters.etaoin/create-browser
   ;;     :cleanup #'shiftlefter.adapters.etaoin/close-browser
   ;;     :provides [:shiftlefter.browser.protocol/IBrowser]}

   ;; Create capability
   (create-capability :etaoin {:headless true})
   ;; => {:ok {:browser ... :etaoin-driver ...}}

   ;; Cleanup capability
   (cleanup-capability :etaoin capability)
   ;; => {:ok :closed}
   ```"
  (:require [clojure.spec.alpha :as s]
            [clojure.spec.gen.alpha :as sgen]
            [clojure.string :as str]
            [shiftlefter.adapters.etaoin :as etaoin]
            [shiftlefter.adapters.playwright :as playwright]
            [shiftlefter.adapters.sms-mock :as sms-mock]
            [shiftlefter.adapters.twilio :as twilio]
            [shiftlefter.sms.adapter-hooks :as sms-hooks]
            [shiftlefter.spec-keys :as spec-keys]))

;; -----------------------------------------------------------------------------
;; Specs — the registry-entry contract (sl-wntk)
;;
;; A custom registry arriving through setup.clj is EXTERNAL INPUT (house
;; boundary-validation rule); these specs are the entry contract's single
;; source of truth. The runner validates live custom registries against
;; ::registry at the setup install boundary (runner/core `run-group!`,
;; :setup/invalid-adapter-registry) — dry-run PREVIEW registries
;; (setup/declared-preview-registry) are data-only by design and are never
;; checked against ::adapter-entry.
;;
;; Fn-valued specs are `ifn?` + s/with-gen (the setup ::start idiom): bare
;; ifn? is ungeneratable (spec_health_test generates every :shiftlefter*
;; spec), and s/fspec is banned here — instrumenting an fspec would
;; generatively INVOKE user lifecycle fns at check time (sl-yvaz).
;; -----------------------------------------------------------------------------

(s/def ::factory (s/with-gen ifn? #(sgen/return (fn [_config] {:ok {}}))))
(s/def ::cleanup (s/with-gen ifn? #(sgen/return (fn [_capability] {:ok :closed}))))
(s/def ::impl-key keyword?)
;; Explicitly-empty :provides is legal at THIS layer — "produces an impl
;; satisfying no protocols" is a truthful entry. The setup DECLARATION
;; layer separately requires novel adapters to declare the :provides KEY
;; (:setup/adapter-decl-missing-provides, sl-e0ml) — that lint is about a
;; declaration omitting the key (preview blindness), not about [] as a
;; value; the two layers complement, they don't contradict.
(s/def ::provides (s/coll-of qualified-keyword?))
(s/def ::on-provision (s/with-gen ifn? #(sgen/return (fn [ctx _impl] ctx))))
(s/def :shiftlefter.adapters.registry.capture/fn
  (s/with-gen ifn? #(sgen/return (constantly nil))))
(s/def :shiftlefter.adapters.registry.capture/scenario-scoped? boolean?)
(s/def ::capture-kind-spec
  (s/keys :req-un [:shiftlefter.adapters.registry.capture/fn]
          :opt-un [:shiftlefter.adapters.registry.capture/scenario-scoped?]))
(s/def ::capture (s/map-of keyword? ::capture-kind-spec))
(s/def ::requires-class string?)
(s/def ::requires-dep string?)
(s/def ::not-bundled-note string?)
;; sl-6q0n (was sl-djlc's :config-keys set): the interface :config this
;; adapter READS, as ONE declaration — a spec name whose `s/keys` form is the
;; closed key set (`config-keys-by-adapter` derives it with spec-keys) and
;; each value's shape. Planning refuses any other key
;; (:config/unknown-interface-key) and a value its spec refuses
;; (:config/invalid-interface-config). Optional: an entry without it is not
;; checked. :adapter-opts is one such key; its CONTENTS are checked against
;; :adapter-opts-spec.
(s/def ::config-spec qualified-keyword?)
;; sl-0jjj: the keys of an interface's `[:config :adapter-opts]` this
;; adapter READS, as ONE declaration — a spec name whose `s/keys` form is
;; both the closed key set (`adapter-opts-by-adapter` derives it from the
;; form) and each key's value shape. Planning refuses any other key
;; (:config/unknown-adapter-opt) and a value that fails its spec
;; (:config/invalid-adapter-opts). Optional, like :config-spec.
(s/def ::adapter-opts-spec qualified-keyword?)
;; sl-3j7c (answers sl-bbqb): how this adapter WEARS a costume — attaches
;; to the costume's already-running Chrome on its debug port instead of
;; launching a browser. `(fn [interface-config port] -> {:ok {:browser
;; <IBrowser> :release (fn []) :alive? (fn [] -> bool|nil) :dead-connection?
;; (fn [ex browser] -> bool)}} | {:error {...}})` — `browser` is the
;; attach's browser that threw (sl-iq8l). :release ends the attach WITHOUT
;; closing the costume's Chrome. Its presence IS the capability flag: an
;; adapter without it cannot wear a costume.
(s/def ::costume-attach (s/with-gen ifn? #(sgen/return (fn [_config _port] {:error {:type :test}}))))

(s/def ::adapter-entry
  (s/keys :req-un [::factory ::cleanup ::provides]
          :opt-un [::impl-key ::on-provision ::capture
                   ::requires-class ::requires-dep ::not-bundled-note
                   ::config-spec ::adapter-opts-spec ::costume-attach]))

(s/def ::registry (s/map-of keyword? ::adapter-entry))

;; The factory contract (AC4): every factory returns the envelope
;; {:ok <impl-or-bundle>} | {:error {...}} — provisioning branches on
;; :error and unwraps :ok (stepengine/exec/provisioning.clj).
(s/def ::ok any?)
(s/def ::error map?)
(s/def ::factory-result
  (s/or :ok (s/keys :req-un [::ok])
        :error (s/keys :req-un [::error])))

;; -----------------------------------------------------------------------------
;; What each bundled adapter reads from its interface :config (sl-6q0n)
;; -----------------------------------------------------------------------------

;; Typed: a string "false" is truthy (the browser ran headless), a string
;; timeout reached etaoin as a string, a non-map :adapter-opts was never
;; read. :members' value has its own message (config/validate-playwright-
;; members); its spec here is the same set.
(s/def :shiftlefter.adapters.config/headless boolean?)
(s/def :shiftlefter.adapters.config/adapter-opts map?)
(s/def :shiftlefter.adapters.config/page-load-timeout-ms pos-int?)
(s/def :shiftlefter.adapters.config/members #{:current :found})
(s/def :shiftlefter.adapters.config/from-number string?)
(s/def :shiftlefter.adapters.config/account-sid string?)
(s/def :shiftlefter.adapters.config/auth-token string?)
(s/def ::etaoin-config
  (s/keys :opt-un [:shiftlefter.adapters.config/headless
                   :shiftlefter.adapters.config/adapter-opts
                   :shiftlefter.adapters.config/page-load-timeout-ms]))
(defn cdp-endpoint?
  "Whether `v` is an address connectOverCDP takes (sl-xh38): a string that
   starts http://, https://, ws:// or wss:// and names a host. A bare port
   or host:port is not one."
  [v]
  (boolean (and (string? v) (re-matches #"(?:https?|wss?)://\S+" v))))
;; sl-xh38: attach to a running Chromium or Electron app instead of
;; launching a browser. What may not sit beside it has its own message
;; (config/validate-playwright-cdp-endpoint).
(s/def :shiftlefter.adapters.config/cdp-endpoint
  (s/with-gen cdp-endpoint? #(sgen/return "http://127.0.0.1:9222")))
(s/def ::playwright-config
  (s/keys :opt-un [:shiftlefter.adapters.config/headless
                   :shiftlefter.adapters.config/adapter-opts
                   :shiftlefter.adapters.config/members
                   :shiftlefter.adapters.config/cdp-endpoint]))
(s/def ::sms-mock-config
  (s/keys :opt-un [:shiftlefter.adapters.config/from-number]))
(s/def ::sms-twilio-config
  (s/keys :opt-un [:shiftlefter.adapters.config/account-sid
                   :shiftlefter.adapters.config/auth-token
                   :shiftlefter.adapters.config/from-number]))

;; -----------------------------------------------------------------------------
;; What each bundled browser adapter reads from :adapter-opts (sl-0jjj)
;; -----------------------------------------------------------------------------

;; Playwright: launch-playwright-browser and launch-options read exactly
;; these three. Every other key was merged into a map nobody read (how
;; :channel went unread until sl-3lq4). :members is refused on its own
;; (sl-74hq, config/validate-playwright-members), so it is not here.
(s/def :shiftlefter.adapters.playwright.opts/browser-type #{:chromium :firefox :webkit})
(s/def :shiftlefter.adapters.playwright.opts/channel string?)
(s/def :shiftlefter.adapters.playwright.opts/headless boolean?)
(s/def ::playwright-adapter-opts
  (s/keys :opt-un [:shiftlefter.adapters.playwright.opts/browser-type
                   :shiftlefter.adapters.playwright.opts/channel
                   :shiftlefter.adapters.playwright.opts/headless]))

;; Etaoin: :adapter-opts reach etaoin.api/chrome UNTRANSLATED, so the keys
;; it reads are etaoin's own option surface — read off the etaoin-source
;; for the version pinned in deps.edn (etaoin-opts-read-at, below; a test
;; fails when the pin moves and this does not): -create-driver,
;; -run-driver*, -run-driver and -connect-driver. ShiftLefter itself reads
;; :path-driver (chromedriver discovery) and :prefs (the hygiene merge).
;; Values are typed where the shape is certain, any? elsewhere; :size's
;; message is config/validate-etaoin-size-opt's (the map-form did-you-mean).
(def etaoin-opts-read-at
  "The etaoin version whose source the ::etaoin-adapter-opts key list was
   read from (sl-0jjj). Re-read the four launch functions and update both
   when deps.edn's etaoin pin changes; `etaoin-opts-pin-test` holds them
   equal."
  "1.1.43")
(s/def :shiftlefter.adapters.etaoin.opts/host string?)
(s/def :shiftlefter.adapters.etaoin.opts/port pos-int?)
(s/def :shiftlefter.adapters.etaoin.opts/webdriver-url string?)
(s/def :shiftlefter.adapters.etaoin.opts/locator string?)
(s/def :shiftlefter.adapters.etaoin.opts/dev any?)
(s/def :shiftlefter.adapters.etaoin.opts/env map?)
(s/def :shiftlefter.adapters.etaoin.opts/log-level any?)
(s/def :shiftlefter.adapters.etaoin.opts/log-stdout any?)
(s/def :shiftlefter.adapters.etaoin.opts/log-stderr any?)
(s/def :shiftlefter.adapters.etaoin.opts/args-driver (s/coll-of string? :kind sequential?))
(s/def :shiftlefter.adapters.etaoin.opts/path-driver string?)
(s/def :shiftlefter.adapters.etaoin.opts/download-dir string?)
(s/def :shiftlefter.adapters.etaoin.opts/path-browser string?)
(s/def :shiftlefter.adapters.etaoin.opts/driver-log-level any?)
(s/def :shiftlefter.adapters.etaoin.opts/post-stop-fns
  (s/with-gen (s/coll-of ifn? :kind sequential?) #(sgen/return [(fn [_driver] nil)])))
(s/def :shiftlefter.adapters.etaoin.opts/webdriver-failed-launch-retries nat-int?)
(s/def :shiftlefter.adapters.etaoin.opts/url string?)
(s/def :shiftlefter.adapters.etaoin.opts/size
  (s/with-gen (s/and sequential? #(= 2 (count %)) #(every? pos-int? %))
    #(sgen/tuple (sgen/large-integer* {:min 1 :max 4000}) (sgen/large-integer* {:min 1 :max 4000}))))
(s/def :shiftlefter.adapters.etaoin.opts/args (s/coll-of string? :kind sequential?))
(s/def :shiftlefter.adapters.etaoin.opts/prefs map?)
(s/def :shiftlefter.adapters.etaoin.opts/proxy map?)
(s/def :shiftlefter.adapters.etaoin.opts/profile string?)
(s/def :shiftlefter.adapters.etaoin.opts/headless boolean?)
(s/def :shiftlefter.adapters.etaoin.opts/user-agent string?)
(s/def :shiftlefter.adapters.etaoin.opts/capabilities map?)
(s/def :shiftlefter.adapters.etaoin.opts/load-strategy (s/or :keyword keyword? :string string?))
(s/def ::etaoin-adapter-opts
  (s/keys :opt-un [:shiftlefter.adapters.etaoin.opts/host
                   :shiftlefter.adapters.etaoin.opts/port
                   :shiftlefter.adapters.etaoin.opts/webdriver-url
                   :shiftlefter.adapters.etaoin.opts/locator
                   :shiftlefter.adapters.etaoin.opts/dev
                   :shiftlefter.adapters.etaoin.opts/env
                   :shiftlefter.adapters.etaoin.opts/log-level
                   :shiftlefter.adapters.etaoin.opts/log-stdout
                   :shiftlefter.adapters.etaoin.opts/log-stderr
                   :shiftlefter.adapters.etaoin.opts/args-driver
                   :shiftlefter.adapters.etaoin.opts/path-driver
                   :shiftlefter.adapters.etaoin.opts/download-dir
                   :shiftlefter.adapters.etaoin.opts/path-browser
                   :shiftlefter.adapters.etaoin.opts/driver-log-level
                   :shiftlefter.adapters.etaoin.opts/post-stop-fns
                   :shiftlefter.adapters.etaoin.opts/webdriver-failed-launch-retries
                   :shiftlefter.adapters.etaoin.opts/url
                   :shiftlefter.adapters.etaoin.opts/size
                   :shiftlefter.adapters.etaoin.opts/args
                   :shiftlefter.adapters.etaoin.opts/prefs
                   :shiftlefter.adapters.etaoin.opts/proxy
                   :shiftlefter.adapters.etaoin.opts/profile
                   :shiftlefter.adapters.etaoin.opts/headless
                   :shiftlefter.adapters.etaoin.opts/user-agent
                   :shiftlefter.adapters.etaoin.opts/capabilities
                   :shiftlefter.adapters.etaoin.opts/load-strategy]))

;; -----------------------------------------------------------------------------
;; Default Registry
;; -----------------------------------------------------------------------------

(def default-registry
  "Built-in adapters shipped with ShiftLefter.

   Currently includes:
   - :etaoin     — Etaoin WebDriver for browser automation
   - :playwright — Playwright for browser automation (requires Playwright dep)
   - :sms-mock   — In-memory mock SMS for tests and CI
   - :sms-twilio — Twilio REST API for SMS

   Naming: browser adapters use the unambiguous vendor name (`:etaoin`,
   `:playwright`). SMS adapters take a `:sms-` prefix because mock/stub
   role names would otherwise collide with future capabilities."
  {:etaoin     {:factory  etaoin/create-browser
                :cleanup  etaoin/close-browser
                :impl-key :browser
                :provides [:shiftlefter.browser.protocol/IBrowser]
                ;; sl-6q0n (sl-djlc): what etaoin/create-browser reads off :config.
                :config-spec ::etaoin-config
                ;; sl-0jjj: what etaoin reads from :adapter-opts
                :adapter-opts-spec ::etaoin-adapter-opts
                ;; sl-3j7c: wears a costume through a WebDriver session
                ;; attached by debuggerAddress.
                :costume-attach etaoin/attach-costume
                ;; sl-3q9r: the browser capture kinds. :console is the
                ;; destructive drain (returns-and-clears, Chrome/Edge only
                ;; — capture-console no-ops legibly elsewhere).
                :capture  {:screenshot  {:fn etaoin/capture-screenshot}
                           :console     {:fn etaoin/capture-console
                                         :scenario-scoped? true}
                           :page-source {:fn etaoin/capture-page-source}}}
   :playwright {:factory  playwright/create-browser
                :cleanup  playwright/close-browser
                :impl-key :browser
                :provides [:shiftlefter.browser.protocol/IBrowser]
                ;; sl-6q0n (sl-djlc): what playwright/create-browser reads off :config.
                :config-spec ::playwright-config
                ;; sl-0jjj: what playwright reads from :adapter-opts
                :adapter-opts-spec ::playwright-adapter-opts
                ;; sl-3j7c: wears a costume through connectOverCDP, on the
                ;; browser's DEFAULT context (a new context is logged out).
                :costume-attach playwright/attach-costume
                ;; Supported but NOT bundled in the run classpath/uberjar
                ;; (sl-gcdu): config load probes :requires-class and fails
                ;; with a not-bundled error naming :requires-dep. Keep the
                ;; version in :requires-dep in step with the :test alias
                ;; pin in deps.edn AND the Maven Central links in
                ;; docs/INSTALL-TIERS.md § Using Playwright (sl-wgnw) —
                ;; three pin sites, one version.
                :requires-class "com.microsoft.playwright.Playwright"
                :requires-dep "com.microsoft.playwright/playwright {:mvn/version \"1.65.0\"}"
                :not-bundled-note "the driver bundle alone is ~230MB"
                ;; sl-sehc: the pull-at-capture kinds. sl-lam0: :console is
                ;; the subscription shape — Playwright has no browser-side
                ;; log, so a listener attached at session birth fills a
                ;; buffer of ours and capture-console drains THAT
                ;; (returns-and-clears, like the WebDriver drain).
                :capture  {:screenshot  {:fn playwright/capture-screenshot}
                           :console     {:fn playwright/capture-console
                                         :scenario-scoped? true}
                           :page-source {:fn playwright/capture-page-source}}}
   ;; sl-uv3r: both SMS factories return the bundle {:sms impl
   ;; :from-number ...}; :impl-key extracts the protocol object for steps
   ;; (the bundle rides :cleanup-handle). Without it, steps received the
   ;; wrapper map and the first send! threw on PersistentArrayMap.
   :sms-mock   {:factory      sms-mock/create-sms
                :cleanup      sms-mock/close-sms
                :impl-key     :sms
                :provides     [:shiftlefter.sms.protocol/ISMS
                               :shiftlefter.sms.protocol/ISMSInbound]
                :config-spec  ::sms-mock-config
                :on-provision sms-hooks/set-scenario-start-ts}
   :sms-twilio {:factory      twilio/create-sms
                :cleanup      twilio/close-sms
                :impl-key     :sms
                :provides     [:shiftlefter.sms.protocol/ISMS]
                :config-spec  ::sms-twilio-config
                :on-provision sms-hooks/set-scenario-start-ts}})

(defn config-keys-by-adapter
  "`{adapter-name {config-key spec}}` for every entry of `registry` that
   declares `:config-spec` (sl-6q0n; sl-djlc) — the table
   `config/normalize` checks an interface's `:config` against, keys and
   values. Entries that declare none are absent, so their interfaces are
   not checked."
  ([] (config-keys-by-adapter default-registry))
  ([registry]
   (into {}
         (keep (fn [[adapter-name entry]]
                 (when-let [spec (and (map? entry) (:config-spec entry))]
                   (when-let [ks (spec-keys/keys-of spec)]
                     [adapter-name ks]))))
         registry)))

(defn adapter-opts-by-adapter
  "`{adapter-name {:spec spec :keys {key qualified-spec}}}` for every entry
   of `registry` that declares `:adapter-opts-spec` (sl-0jjj) — the table
   `config/normalize` checks an interface's `[:config :adapter-opts]`
   against. Entries that declare none are absent, so their interfaces'
   :adapter-opts are not checked."
  ([] (adapter-opts-by-adapter default-registry))
  ([registry]
   (into {}
         (keep (fn [[adapter-name entry]]
                 (when-let [spec (and (map? entry) (:adapter-opts-spec entry))]
                   (when-let [ks (spec-keys/keys-of spec)]
                     [adapter-name {:spec spec :keys ks}]))))
         registry)))

;; -----------------------------------------------------------------------------
;; Registry Validation (sl-wntk) — legible boundary errors for custom registries
;; -----------------------------------------------------------------------------

(def known-entry-keys
  "Every key the framework reads off a registry entry. `s/keys` maps are
   open, so a typo'd OPTIONAL key (:implkey, :captur) would pass the spec
   silently and the entry would misbehave at use-time — exactly the failure
   the boundary check exists to kill. Unknown-key detection pairs with the
   spec (config-lint / doctor precedent)."
  #{:factory :cleanup :impl-key :provides :on-provision :capture
    :requires-class :requires-dep :not-bundled-note :config-spec
    :adapter-opts-spec :costume-attach})

(defn- entry-problems
  "Problems with one registry entry: spec violations (legible s/explain-str)
   and unknown keys. Empty seq = conforming entry."
  [entry]
  (let [spec-problem (when-not (s/valid? ::adapter-entry entry)
                       [{:problem :spec-violation
                         :explain-str (s/explain-str ::adapter-entry entry)
                         :explain-data (s/explain-data ::adapter-entry entry)}])
        unknown (when (map? entry)
                  (for [k (keys entry)
                        :when (not (contains? known-entry-keys k))]
                    {:problem :unknown-key
                     :key k
                     :known (vec (sort known-entry-keys))}))]
    (concat spec-problem unknown)))

(defn- describe-entry-problem [{:keys [problem explain-str key known]}]
  (case problem
    :spec-violation (str/trim-newline explain-str)
    :unknown-key (str "unknown entry key " key
                      " (known: " (str/join " " known) ")")))

(defn registry-problems
  "Validate a LIVE adapter registry against the entry contract
   (::adapter-entry + unknown-key detection). This is the setup install
   boundary's validator (runner/core `run-group!`): a malformed custom
   entry fails at installation with a legible message instead of an
   incidental error at first use.

   Returns nil when the registry conforms, else a vector of problem maps:
   - {:problem :not-a-map :message <legible line>}    — registry itself;
     DIRECT-invocation guard only: at the run-group! boundary a non-map
     registry never reaches this fn — the ::start-result spec gate
     (::adapter-registry is (s/nilable map?)) rejects it first as
     :setup/invalid-start-result (sl-t86d, ruled honest-shape: the arm
     stays as this fn's own boundary check for public callers)
   - {:problem :non-keyword-adapter-name :name <...>} — bad key
   - {:adapter <kw> :problems [{:problem :spec-violation :explain-str ...
      :explain-data ...} | {:problem :unknown-key :key ... :known [...]}]
      :message <one legible line per problem>}        — per entry

   Never applied to dry-run PREVIEW registries (data-only by design)."
  [registry]
  (if-not (map? registry)
    [{:problem :not-a-map
      :message (str "adapter registry is not a map: " (pr-str registry))}]
    (let [bad-names (for [k (keys registry)
                          :when (not (keyword? k))]
                      {:problem :non-keyword-adapter-name
                       :name (pr-str k)
                       :message (str "adapter registry key " (pr-str k)
                                     " is not a keyword")})
          bad-entries (for [[adapter-name entry] (sort-by (comp str key) registry)
                            :let [problems (vec (entry-problems entry))]
                            :when (seq problems)]
                        {:adapter adapter-name
                         :problems problems
                         :message (str "adapter " adapter-name ": "
                                       (str/join "; " (map describe-entry-problem
                                                           problems)))})
          all (vec (concat bad-names bad-entries))]
      (when (seq all) all))))

;; -----------------------------------------------------------------------------
;; Registry Operations
;; -----------------------------------------------------------------------------

(defn get-adapter
  "Look up an adapter by name.

   Parameters:
   - adapter-name: Keyword identifying the adapter (e.g., :etaoin)
   - registry: Optional registry map (defaults to default-registry)

   Returns:
   - Success: {:factory fn :cleanup fn}
   - Error: {:error {:type :adapter/unknown :adapter name :known [...]}}

   Examples:
   ```clojure
   (get-adapter :etaoin)
   ;; => {:factory #function :cleanup #function}

   (get-adapter :unknown)
   ;; => {:error {:type :adapter/unknown :adapter :unknown :known [:etaoin :playwright]}}
   ```"
  ([adapter-name]
   (get-adapter adapter-name default-registry))
  ([adapter-name registry]
   (if-let [adapter (get registry adapter-name)]
     adapter
     {:error {:type :adapter/unknown
              :adapter adapter-name
              :known (vec (keys registry))}})))

(defn costume-attach
  "The named adapter's `:costume-attach` fn (sl-3j7c), or nil when the
   adapter is unknown or cannot wear a costume."
  ([adapter-name]
   (costume-attach adapter-name default-registry))
  ([adapter-name registry]
   (get-in registry [adapter-name :costume-attach])))

(defn adapters-without-costume-attach
  "The adapters KNOWN to `registry` (default: `default-registry`) that
   cannot wear a costume — the set the config lint and the derived-denials
   planner's guard refuse a costume on (sl-bbqb, sl-3j7c). An adapter the
   registry does not know is not in it: a project's own registry arrives
   from setup.clj after planning, so planning cannot say (the sl-djlc
   bound); provisioning refuses at run time instead."
  ([] (adapters-without-costume-attach default-registry))
  ([registry]
   (into #{} (for [[k entry] registry :when (nil? (:costume-attach entry))] k))))

(defn known-adapters
  "Returns list of known adapter names from the registry."
  ([]
   (known-adapters default-registry))
  ([registry]
   (vec (keys registry))))

(defn provides
  "Return the set of protocol qualified-keywords the named adapter satisfies.

   Returns an empty set when the adapter is unknown or has no `:provides`
   declared. Used by the suite-load lint (sl-unz) for `:requires-protocols`
   capability gating.

   ```clojure
   (provides :sms-mock)
   ;; => #{:shiftlefter.sms.protocol/ISMS
   ;;     :shiftlefter.sms.protocol/ISMSInbound}
   ```"
  ([adapter-name]
   (provides adapter-name default-registry))
  ([adapter-name registry]
   (let [entry (get registry adapter-name)]
     (set (:provides entry)))))

(defn class-available?
  "True when `class-name` (a string) is loadable on the current classpath.

   The probe behind adapter availability checks (sl-gcdu). Tests redef this
   to simulate an adapter's extra dependency being absent — the unit-test
   classpath always has Playwright, so the negative path can't be exercised
   for real."
  [class-name]
  (try
    (Class/forName class-name)
    true
    (catch Throwable _ false)))

(defn- bundled-alternatives
  "Adapter names in `registry` that provide any of the same protocols as
   `entry` without requiring an extra dependency — the 'use X instead'
   remedy for a not-bundled adapter. Sorted for stable messages."
  [registry adapter-name entry]
  (let [wanted (set (:provides entry))]
    (->> registry
         (keep (fn [[k e]]
                 (when (and (not= k adapter-name)
                            (nil? (:requires-class e))
                            (some wanted (:provides e)))
                   k)))
         (sort-by name)
         vec)))

(defn adapter-unavailable-error
  "Config-load availability check for one interface's adapter (sl-gcdu).

   When the adapter's registry entry declares `:requires-class` and that
   class is not on the current classpath, returns a structured
   `:config/adapter-not-bundled` error naming both remedies: switch to a
   bundled alternative providing the same protocols, or add the
   `:requires-dep` coordinates. Returns nil when the adapter is unknown,
   fully bundled, or its dependency is present — callers treat nil as
   'nothing wrong here'.

   Fires at config load (runner's Stage 1) so a dead-end config fails as a
   planning error (exit 2) instead of at first capability provisioning."
  ([interface-name adapter-name]
   (adapter-unavailable-error interface-name adapter-name default-registry))
  ([interface-name adapter-name registry]
   (let [entry (get registry adapter-name)
         cls (:requires-class entry)]
     (when (and cls (not (class-available? cls)))
       (let [alternatives (bundled-alternatives registry adapter-name entry)]
         {:type :config/adapter-not-bundled
          :message (str (str/capitalize (name adapter-name))
                        " is supported but not bundled"
                        (when-let [note (:not-bundled-note entry)]
                          (str " (" note ")"))
                        " — "
                        (when (seq alternatives)
                          (str "use " (str/join " or " alternatives)
                               " (bundled), or "))
                        "add " (:requires-dep entry) " to your deps.edn, "
                        "or drop the resolved jars in sl/lib/ "
                        "(docs/INSTALL-TIERS.md)")
          :data {:interface interface-name
                 :adapter adapter-name
                 :requires-class cls}})))))


(defn adapter-availability-errors
  "Probe every configured interface's adapter for classpath availability
   (sl-gcdu). An adapter that is supported-but-not-bundled (registry declares
   `:requires-class`, e.g. :playwright) with its dependency absent is a
   dead-end config: it would load clean and only fail per-scenario at
   provisioning. Returns a vector of `:config/adapter-not-bundled` errors
   (empty when all adapters are available), sorted by interface name for
   stable output.

   `interfaces` is the config's interface map (`config/get-interfaces`).
   The probe asks what is reachable on the classpath NOW, each call; it is
   not a fact recorded when the jar was built.

   ONE fn for both surfaces (sl-j2c3, parity rule 1): the run's config
   stage and the projection (`sl orient`) both call it, so they cannot
   disagree about the same config.

   Shape-safe (sl-a7sx, Warden W-B2): a non-map `interfaces` or a non-map
   entry is normalize's error to name (:config/invalid-interface(s)); this
   probe returns [] for them instead of throwing on the destructure."
  [interfaces]
  (if-not (map? interfaces)
    []
    (->> interfaces
         (sort-by (comp name key))
         (into []
               (keep (fn [[iface-name iface-cfg]]
                       (when (map? iface-cfg)
                         (adapter-unavailable-error
                          iface-name (:adapter iface-cfg)))))))))

(defn on-provision
  "Return the adapter's `:on-provision` hook fn, or nil.

   The hook is `(fn [ctx impl] -> ctx)`, invoked by the engine after
   `cap/assoc-capability` so an adapter can seed scenario state (e.g.,
   `:sms/scenario-start-ts`) without the engine knowing about it.

   Returns nil when the adapter is unknown or declares no hook —
   callers should treat nil as 'skip the hook step'."
  ([adapter-name]
   (on-provision adapter-name default-registry))
  ([adapter-name registry]
   (get-in registry [adapter-name :on-provision])))

(defn capture-kinds
  "Return the adapter's `:capture` map ({kind {:fn ... :scenario-scoped?
   ...}}), or {} when the adapter is unknown or contributes no kinds
   (sl-3q9r)."
  ([adapter-name]
   (capture-kinds adapter-name default-registry))
  ([adapter-name registry]
   (get-in registry [adapter-name :capture] {})))

(defn capture-spec
  "Return the adapter's capture spec for `kind` ({:fn ... :scenario-scoped?
   ...}), or nil — an unsupported kind on this adapter's capabilities is a
   no-op, never an error (sl-3q9r)."
  ([adapter-name kind]
   (capture-spec adapter-name kind default-registry))
  ([adapter-name kind registry]
   (get-in registry [adapter-name :capture kind])))

(defn impl-key
  "Return the adapter's `:impl-key`, or nil.

   When non-nil, the factory wraps the protocol-bearing impl under this key
   and provisioning should extract `(get factory-result impl-key)` as the
   step-facing impl, keeping the full result as the cleanup handle. nil means
   the factory's result is itself the impl (the default / SMS-bundle path)."
  ([adapter-name]
   (impl-key adapter-name default-registry))
  ([adapter-name registry]
   (get-in registry [adapter-name :impl-key])))

(defn check-extracted-impl
  "Verify an `:impl-key` adapter's extracted impl satisfies its `:provides`.

   Guards the sl-091 failure mode: a wrapping factory whose `:impl-key`
   points at the wrong (or no) sub-value, silently storing a non-protocol
   object as the capability impl. The `:impl-key` declaration is a promise
   that the extracted value satisfies every declared protocol; this enforces
   it at provision time so the failure is a clear error rather than a cryptic
   'no protocol impl' at the first step.

   Only adapters that declare `:impl-key` are checked. Adapters without one
   return the factory result verbatim (or a bundle the interface consumes by
   convention, like SMS, whose `:provides` describes a nested object) and are
   exempt.

   Returns:
   - nil                     — satisfied, or adapter has no `:impl-key`/`:provides`
   - vector of keywords      — the `:provides` protocols the impl fails to
                                satisfy (or that could not be resolved)"
  ([adapter-name impl]
   (check-extracted-impl adapter-name impl default-registry))
  ([adapter-name impl registry]
   (when (impl-key adapter-name registry)
     (let [declared (provides adapter-name registry)
           ;; Style exception: requiring-resolve on a :provides keyword is
           ;; resolution-for-validation, not dynamic dispatch — :provides is
           ;; deliberately data (keywords), so calling satisfies? requires
           ;; turning the keyword into its protocol object. No protocol-var
           ;; alternative without coupling the registry to every protocol ns.
           unsatisfied (remove (fn [proto-kw]
                                 (try
                                   (satisfies? @(requiring-resolve (symbol proto-kw))
                                               impl)
                                   (catch Throwable _ false)))
                               declared)]
       (when (seq unsatisfied)
         (vec unsatisfied))))))

;; -----------------------------------------------------------------------------
;; Capability Operations
;; -----------------------------------------------------------------------------

(defn create-capability
  "Create a capability using the named adapter.

   Parameters:
   - adapter-name: Keyword identifying the adapter
   - config: Configuration map passed to the adapter's factory
   - registry: Optional registry map (defaults to default-registry)

   Returns:
   - Success: Result from adapter's factory (typically {:ok {...}})
   - Error: {:error {:type :adapter/unknown ...}} if adapter not found
   - Error: Result from factory on creation failure
   - Error: {:error {:type :adapter/factory-threw ...}} when the factory
     throws (sl-1xen)

   Examples:
   ```clojure
   (create-capability :etaoin {:headless true})
   ;; => {:ok {:browser #EtaoinBrowser{...} :etaoin-driver {...}}}
   ```"
  ([adapter-name config]
   (create-capability adapter-name config default-registry))
  ([adapter-name config registry]
   (let [adapter (get-adapter adapter-name registry)]
     (if (:error adapter)
       adapter
       ;; sl-1xen: a factory is user code when a project supplies the
       ;; adapter; its throw is that scenario's failed provisioning (exit
       ;; 4), never a runner crash (exit 3). Under parallel provisioning an
       ;; escaped throw also lost the sibling interface that DID come up:
       ;; returned as {:error}, the eager phase's ctx merge (sl-uu7x)
       ;; hands it to cleanup.
       (try
         ((:factory adapter) config)
         (catch Throwable t
           {:error {:type :adapter/factory-threw
                    :adapter adapter-name
                    :message (str "adapter " (pr-str adapter-name) " :factory threw: "
                                  (.getName (class t)) ": " (ex-message t))
                    :cause (.getName (class t))}}))))))

;; The instrumentable face of the factory contract (sl-wntk): under test
;; instrumentation the :args spec shape-checks every custom registry that
;; flows through these fns (stest/instrument checks :args only); the :ret
;; envelope is the registered contract — runtime envelope handling stays in
;; provisioning's :error branch, unchanged.
(s/fdef create-capability
  :args (s/cat :adapter-name keyword?
               :config (s/nilable map?)
               :registry (s/? ::registry))
  :ret ::factory-result)

(defn cleanup-capability
  "Clean up a capability using the named adapter.

   Parameters:
   - adapter-name: Keyword identifying the adapter
   - capability: Capability to clean up (as returned by create-capability)
   - registry: Optional registry map (defaults to default-registry)

   Returns:
   - Success: Result from adapter's cleanup (typically {:ok :closed})
   - Error: {:error {:type :adapter/unknown ...}} if adapter not found
   - Error: Result from cleanup on failure

   Examples:
   ```clojure
   (cleanup-capability :etaoin {:browser b :etaoin-driver d})
   ;; => {:ok :closed}
   ```"
  ([adapter-name capability]
   (cleanup-capability adapter-name capability default-registry))
  ([adapter-name capability registry]
   (let [adapter (get-adapter adapter-name registry)]
     (if (:error adapter)
       adapter
       ((:cleanup adapter) capability)))))

(s/fdef cleanup-capability
  :args (s/cat :adapter-name keyword?
               :capability any?
               :registry (s/? ::registry))
  :ret ::factory-result)
