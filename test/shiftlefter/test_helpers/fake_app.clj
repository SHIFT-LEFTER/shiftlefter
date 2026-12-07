(ns shiftlefter.test-helpers.fake-app
  "A fake APPLICATION for the derived-denials executor tests (sl-5ns1): an
   in-memory IBrowser routed like `test/fixtures/denials-project`'s app —
   Login at /login, Dashboard and Admin behind a login, Nav.admin-link
   rendered only for a logged-in browser — plus the mock adapter registry
   that hands out one fresh fake per provisioning. The admin macro's four
   built-in browser steps (open Login, fill email, fill password, click
   submit) log a fake in when the password is the fixture's.

   Behavior knobs (a map): `:escalate?` (the anonymous browser is let into
   Admin), `:throw-on-click?` (the submit click throws — the recipe fails),
   `:dead?` (every navigation throws a transport-class error),
   `:playwright-dies-mid-look?` (every look throws Playwright's
   connection-lost error, composed at the boundary — sl-gcuz; a string
   gives the words, sl-rowy),
   `:never-log-in?` (the click is a no-op — a login that silently did not
   take), `:hide-admin-link?` (the logged-in nav never renders
   Nav.admin-link — what a wrong locator looks like: absent for everyone,
   sl-ilq3), `:admin-link-after-ms` (the logged-in nav renders
   Nav.admin-link only that many ms after the page was opened — a late
   control, Tower's pin P4), `:now` (the clock the late control is timed
   on — the executor's fake clock in the tests, sl-dej4; the JVM's when
   absent). `:late-controls` (`{[region el] ms}`: that control renders
   only that many ms after the page was opened, for EVERY browser that
   would see it — the generalised late control, sl-fdv7).

   The disabled control (S16, sl-tf6n): `:disabled-controls` (a set of
   `[region el]` the app renders DISABLED for every browser — a Save button
   on an empty form), `:guest-sees` (controls the nav renders for a browser
   that is NOT logged in too), `:disabled-for-guests` (controls disabled
   while not logged in — greyed out for strangers), `:enabled-after-ms`
   (`{[region el] ms}`: disabled until that many ms after the page opened —
   a control that enables once the form has loaded).

   The mount (sl-5tam): `:mount \"/app\"` serves the app under that path —
   the harness's base URL becomes http://fake/app, a navigation is routed
   with the prefix stripped (an address outside it reaches nothing), and
   `get-url` answers with the prefix.

   The reported address (sl-u4nl): `:report-url` (a fn of the address the
   app would report → what `get-url` answers), for an address the browser
   reports with characters java.net.URI refuses (`str` a `?q=a|b` onto it),
   one nothing can parse, or about:blank.

   A browser that cannot start (sl-jbuz): `:launch-fails?` — every
   provisioning answers the factory's error, as a missing or mismatched
   driver does.

   Two matches (sl-jmks): `:ambiguous-elements` (a set of `[region el]`
   whose locator the app renders TWICE — `visible?` raises the adapters'
   two-matches refusal, `errors/ambiguous-target`, as both real adapters
   now do).

   A failed control read (sl-b2fz): `:guest-enabled-throws` (`{[region el]
   :ambiguous | :driver-error | :pw-timeout}`: for a browser that is NOT logged in, the
   `enabled?` read of that control throws — the adapters' two-matches
   refusal (a second match appeared after the visibility read), or a
   composed driver answer that is not \"no such element\"). A logged-in
   browser reads it cleanly, so the logged-in witness still sees it.
   `:guest-visible-throws` (the same, on the `visible?` read).

   A page that moves on (sl-t7l1): `:guest-redirect {path {:after ms :to p
   :shows #{[region el] …}}}` — for a browser that is NOT logged in, that
   many ms after `path` was opened the app navigates by itself to `p`,
   showing `:shows` there (a delayed redirect). Applied lazily, at the
   next read.

   A toast over the content (sl-i5a2): `:guest-toast {path {:content
   #{[region el] …} :notice [region el] :content-until ms}}` — for a
   browser that is NOT logged in, `path` stays at its own address and shows
   `:content` (the page's own elements: its landmark) AND `:notice` (an
   error notice) together; with `:content-until`, the content is taken away
   that many ms after the page was opened and the notice stays."
  (:require [clojure.string :as str]
            [shiftlefter.browser.errors :as errors]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.intent.loader :as loader]
            [shiftlefter.test-helpers.adapter-registry :as mock]))

(def root "test/fixtures/denials-project/sl/")

(defn abs-path [rel] (.getAbsolutePath (java.io.File. ^String (str root rel))))

(def intents (delay (:ok (loader/load-all-intents (str root "glossary/intents")))))

(defn q [region el] (:ok (loader/get-binding @intents region el :web)))

(defn route
  "What the app shows at `path` for a browser that is or is not logged in:
   `{:path :visible}`, `:visible` a set of [region el]."
  [path logged-in? {:keys [escalate? hide-admin-link? guest-sees]}]
  (let [login {:path "/login" :visible #{["Login" "submit"] ["Login" "email"] ["Login" "password"]}}
        nav (if logged-in?
              (cond-> #{["Nav" "dashboard-link"]}
                (not hide-admin-link?) (conj ["Nav" "admin-link"]))
              (set guest-sees))]
    (case path
      "/admin" (if (or logged-in? escalate?)
                 {:path "/admin" :visible (into #{["Admin" "user-table"]} nav)}
                 login)
      "/dashboard" (if logged-in? {:path "/dashboard" :visible (conj nav ["Dashboard" "greeting"])} login)
      "/login" (update login :visible into nav)
      ;; an address shut to everyone (S22): the app sends every browser to
      ;; Login, logged in or not
      "/reports" login
      {:path path :visible #{}})))

(defn- read-failure
  "What a failed read throws, as the real adapters compose it (sl-b2fz)."
  [kind op locator]
  (case kind
    :ambiguous (errors/ambiguous-target op locator 2)
    :driver-error (errors/driver-failure
                   (ex-info "throw+" {:type :etaoin/http-error :status 500
                                      :response {:value {:error "unknown error"
                                                         :message "unknown error: cannot determine loading status"}}})
                   op locator)
    ;; sl-59jn: a Playwright auto-wait that ran out — the adapter's composed
    ;; TimeoutError (`errors/playwright-timeout?`), its own default on a page
    ;; that did not answer
    :pw-timeout (ex-info (str (name op) " " (pr-str (:q locator)) " — TimeoutError: Timeout 30000ms exceeded.")
                         {:type :playwright/error :class "com.microsoft.playwright.TimeoutError"
                          :boundary true :op op :target locator})
    ;; sl-900i: the thread interrupted mid-look — bare, and as a driver call
    ;; whose channel the interrupt closed
    :interrupt (InterruptedException. "sleep interrupted")
    :interrupt-wrapped (ex-info "throw+" {:type :etaoin/http-ex}
                                (java.nio.channels.ClosedByInterruptException.))))

(defn fake-browser
  "One fresh browser over the fake app."
  [behavior]
  (let [state (atom {:path "/" :visible #{} :filled {} :logged-in? false :opened-at 0})
        now (or (:now behavior) #(System/currentTimeMillis))
        show! (fn [path]
                (let [toast (when-not (:logged-in? @state) (get (:guest-toast behavior) path))
                      {:keys [path visible]} (if toast
                                               {:path path :visible (conj (set (:content toast)) (:notice toast))}
                                               (route path (:logged-in? @state) behavior))]
                  (swap! state assoc :path path
                         ;; `:blank-shell?`: the app ANSWERS every address with an
                         ;; empty page — a served page is an answer (pin P1's
                         ;; other direction), never unobserved
                         :visible (if (:blank-shell? behavior) #{} visible)
                         :toast toast
                         :opened-at (now))))
        redirect! (fn []
                    (let [{:keys [path opened-at logged-in?]} @state]
                      (when-let [{:keys [after to shows]} (and (not logged-in?) (get (:guest-redirect behavior) path))]
                        (when (>= (- (now) opened-at) after)
                          (swap! state assoc :path to :visible (set shows) :toast nil :opened-at (now))))))
        late? (fn [[r e]]
                ;; `:admin-link-after-ms`: the admin link is there, but not yet;
                ;; `:late-controls`: any control, the same way (sl-fdv7)
                (let [ms (or (get (:late-controls behavior) [r e])
                             (when (= ["Nav" "admin-link"] [r e]) (:admin-link-after-ms behavior)))]
                  (and ms (< (- (now) (:opened-at @state)) ms))))]
    #_{:clj-kondo/ignore [:missing-protocol-method]}
    (reify bp/IBrowser
      (open-to! [this url]
        (when (:dead? behavior)
          (throw (ex-info "connection refused" {:error/class :observation :type :etaoin/http-ex})))
        ;; `:refuse-navigation?`: the APP is dead but the driver is fine —
        ;; what ChromeDriver answers to a navigation nothing listens on
        ;; (sl-c809 pin P1), composed at the adapter boundary as the real
        ;; adapter would compose it.
        (when (:refuse-navigation? behavior)
          (throw (errors/driver-failure
                  (ex-info "throw+" {:type :etaoin/http-error :status 500
                                     :response {:value {:error "unknown error"
                                                        :message "unknown error: net::ERR_CONNECTION_REFUSED\n  (Session info: chrome=157.0.8103.78)"}}})
                  :open-to! url)))
        (let [raw (.getPath (java.net.URI. ^String url))
              ;; `:mount` (sl-5tam): the app is served under that prefix —
              ;; an address outside it reaches nothing of the app
              mount (:mount behavior)
              path (cond (nil? mount) raw
                         (str/starts-with? raw (str mount "/")) (subs raw (count mount))
                         :else (str "/not-mounted" raw))]
          ;; `:on-open`: a fn of the path, called on every navigation (the
          ;; one-visit-per-page test counts them).
          (when-let [f (:on-open behavior)] (f path))
          (show! path))
        this)
      (get-url [_]
        (redirect!)
        (let [url (str "http://fake" (:mount behavior) (:path @state))]
          ;; `:report-url` (sl-u4nl): the address as the browser reports it
          ((or (:report-url behavior) identity) url)))
      (visible? [_ locator]
        ;; `:playwright-dies-mid-look?` (sl-gcuz): the Playwright browser
        ;; went away during a look, composed as the adapter composes it.
        ;; true = the browser's words; a string = those words (sl-rowy: the
        ;; driver process's).
        (when-let [dies (:playwright-dies-mid-look? behavior)]
          (throw (errors/driver-failure
                  (com.microsoft.playwright.PlaywrightException.
                   ^String (if (string? dies) dies "Browser has been closed"))
                  :visible? locator)))
        (redirect!)
        (when (some (fn [[r e]] (= (q r e) (:q locator))) (:ambiguous-elements behavior))
          (throw (errors/ambiguous-target :visible? locator 2)))
        (when-not (:logged-in? @state)
          (when-let [kind (some (fn [[[r e] kind]] (when (= (q r e) (:q locator)) kind)) (:guest-visible-throws behavior))]
            (throw (read-failure kind :visible? locator))))
        (let [{:keys [toast opened-at]} @state
              ;; `:guest-toast`'s `:content-until`: the content is gone, the notice stays
              gone (if (and toast (:content-until toast) (>= (- (now) opened-at) (:content-until toast)))
                     (set (:content toast))
                     #{})]
          (contains? (set (map (fn [[r e]] (q r e)) (remove #(or (late? %) (gone %)) (:visible @state))))
                     (:q locator))))
      (fill! [this locator text] (swap! state assoc-in [:filled (:q locator)] text) this)
      (click! [this locator]
        (when (= (q "Login" "submit") (:q locator))
          (when (:throw-on-click? behavior)
            (throw (ex-info "the submit button is not interactable" {:type :browser/not-interactable})))
          (when (and (not (:never-log-in? behavior))
                     (= "correct horse" (get-in @state [:filled (q "Login" "password")])))
            (swap! state assoc :logged-in? true)
            (show! "/dashboard")))
        this)
      (enabled? [_ locator]
        (redirect!)
        (when-not (:logged-in? @state)
          (when-let [kind (some (fn [[[r e] kind]] (when (= (q r e) (:q locator)) kind)) (:guest-enabled-throws behavior))]
            (throw (read-failure kind :enabled? locator))))
        ;; S16: the fake's "enabled" reading, by knob
        (let [pairs (concat (:disabled-controls behavior) (:disabled-for-guests behavior)
                            (keys (:enabled-after-ms behavior)))
              pair (some (fn [[r e]] (when (= (q r e) (:q locator)) [r e])) pairs)]
          (not (and pair
                    (or (contains? (set (:disabled-controls behavior)) pair)
                        (and (contains? (set (:disabled-for-guests behavior)) pair)
                             (not (:logged-in? @state)))
                        (when-let [ms (get (:enabled-after-ms behavior) pair)]
                          (< (- (now) (:opened-at @state)) ms)))))))
      (element-count [_ _] 0)
      (get-text [_ _] "")
      (query-all [_ _ _] []))))

(defn harness
  "`{:registry :interfaces :config :created :closed}` for one run: the mock
   registry whose adapter (`:fakeweb` unless `:adapter` says otherwise)
   hands out a fresh fake per provisioning (`created` counts them, `closed`
   collects the cleanups), the one `:web` instance, and a config shaped like
   the runner's resolved one (absolute macro and glossary paths, fast
   timing — or the `:timing` given)."
  ([behavior] (harness behavior {}))
  ([behavior {:keys [adapter timing]
              :or {adapter :fakeweb timing {:deadline-ms 600 :interval-ms 10 :settle-ms 40}}}]
   (let [created (atom 0)
         closed (atom [])
         registry (mock/registry
                   {adapter {:impl-key :browser
                             :factory (fn [_]
                                        (if (:launch-fails? behavior)
                                          ;; sl-jbuz: the browser cannot be started
                                          ;; (the driver missing, the wrong version)
                                          {:error {:type :browser/launch-failed
                                                   :message "session not created: This version of ChromeDriver only supports Chrome version 156"}}
                                          (do (swap! created inc)
                                              {:ok {:browser (fake-browser behavior) :driver :fake}})))
                             :provides [:shiftlefter.browser.protocol/IBrowser]
                             :cleanup (fn [h] (swap! closed conj h) {:ok :closed})}})
         interfaces {:web {:type :web :adapter adapter :config {:base-url (str "http://fake" (:mount behavior))}}}]
     {:registry registry
      :interfaces interfaces
      :created created
      :closed closed
      :config {:runner {:macros {:enabled? true :registry-paths [(abs-path "macros/admin.ini")]}}
               :interfaces interfaces
               :costumes {:member {:interface :web}}
               :glossaries {:subjects (abs-path "glossary/subjects.edn")
                            :intents (abs-path "glossary/intents")}
               :enforcement {:unknown-subject :error :unknown-verb :warn
                             :unknown-object :error :unknown-interface :error}
               :timing timing}})))
