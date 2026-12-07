(ns shiftlefter.webdriver.playwright.browser-test
  (:require [clojure.test :refer [deftest is testing use-fixtures]]
            [shiftlefter.demo.fixture.catalog]
            [shiftlefter.demo.fixture.login]
            [shiftlefter.demo.fixture.server :as fixture-server]
            [clojure.string :as str]
            [shiftlefter.webdriver.playwright.browser :as pw-browser]
            [shiftlefter.webdriver.playwright.keys :as pw-keys]
            [shiftlefter.browser.locators :as locators]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.browser.prune :as prune]))

;; =============================================================================
;; Unit Tests (no live browser required)
;; =============================================================================

;; -----------------------------------------------------------------------------
;; Protocol Satisfaction
;; -----------------------------------------------------------------------------

(deftest protocol-satisfaction-test
  (testing "PlaywrightBrowser satisfies IBrowser protocol"
    (let [browser (pw-browser/make-playwright-browser
                   nil {:playwright nil :browser nil :context nil
                        :last-dialog (atom nil) :active-frame (atom nil)})]
      (is (satisfies? bp/IBrowser browser)))))

;; -----------------------------------------------------------------------------
;; Locator Translation
;; -----------------------------------------------------------------------------

(deftest locator-translation-test
  (testing "CSS selector"
    (is (= ".login-form"
           (#'pw-browser/resolve-playwright-selector {:q {:css ".login-form"}}))))

  (testing "XPath selector gets xpath= prefix"
    (is (= "xpath=//div[@id='main']"
           (#'pw-browser/resolve-playwright-selector {:q {:xpath "//div[@id='main']"}}))))

  (testing "ID selector becomes CSS #id"
    (is (= "#username"
           (#'pw-browser/resolve-playwright-selector {:q {:id "username"}}))))

  (testing "Tag selector passes through"
    (is (= "button"
           (#'pw-browser/resolve-playwright-selector {:q {:tag "button"}}))))

  (testing "Class selector becomes CSS .class"
    (is (= ".btn-primary"
           (#'pw-browser/resolve-playwright-selector {:q {:class "btn-primary"}}))))

  (testing "Name selector becomes attribute selector"
    (is (= "[name='email']"
           (#'pw-browser/resolve-playwright-selector {:q {:name "email"}}))))

  (testing "String passthrough"
    (is (= "#direct-selector"
           (#'pw-browser/resolve-playwright-selector {:q "#direct-selector"}))))

  (testing "Keyword passthrough"
    (is (= "my-element"
           (#'pw-browser/resolve-playwright-selector {:q :my-element}))))

  (testing "Unknown map selector throws"
    (is (thrown? clojure.lang.ExceptionInfo
                (#'pw-browser/resolve-playwright-selector {:q {:bogus "x"}})))))

;; -----------------------------------------------------------------------------
;; Key Translation
;; -----------------------------------------------------------------------------

(deftest key-translation-test
  ;; Post-split (sl-52ly) the token arriving here is a W3C key name or a
  ;; single literal character — the etaoin-unicode decode path is gone.
  ;; Whole-set identity-except-Space is pinned by keys_parity_test.
  (testing "W3C names pass through as themselves"
    (is (= "Enter" (pw-keys/translate-key-string "Enter")))
    (is (= "ArrowUp" (pw-keys/translate-key-string "ArrowUp")))
    (is (= "Meta" (pw-keys/translate-key-string "Meta"))))

  (testing "the sole exception: Space is the single space character"
    (is (= " " (pw-keys/translate-key-string "Space"))))

  (testing "single literal characters pass through"
    (is (= "a" (pw-keys/translate-key-string "a")))
    (is (= "1" (pw-keys/translate-key-string "1"))))

  (testing "name-level chords pass through Playwright-native (sl-eecq, parked)"
    (is (= "Shift+a" (pw-keys/translate-key-string "Shift+a")))))

;; -----------------------------------------------------------------------------
;; The two `:members` modes: call-count contracts (sl-tnx, sl-x7rw)
;;
;; Playwright's Java API is interfaces, so the whole surface reifies — these
;; tests count real invocations at the two mode seams with no live
;; browser. Both modes make exactly ONE round trip per hop regardless of
;; candidate count: :found one evaluateHandle (members are handles), :current one
;; evaluate (sl-x7rw; members are Locators by position).
;; -----------------------------------------------------------------------------

(defn- fake-element-handle []
  (reify com.microsoft.playwright.ElementHandle))

(defn- fake-el-jshandle
  "A JSHandle property whose asElement yields `eh` (nil ⇒ non-element)."
  [eh]
  (reify com.microsoft.playwright.JSHandle
    (asElement [_] eh)))

(defn- fake-array-handle
  "The `nodes` array JSHandle inside the script's result: getProperties yields
   `props` (a map, deliberately orderable by the caller); records disposal."
  [props disposed?]
  (reify com.microsoft.playwright.JSHandle
    (getProperties [_] (java.util.LinkedHashMap. ^java.util.Map props))
    (dispose [_] (reset! disposed? true))))

(defn- fake-result-handle
  "The result object JSHandle evaluateHandle returns (sl-8c3l): `error` is a
   handle whose jsonValue is nil (no error), `nodes` is `arr-handle`."
  [arr-handle]
  (reify com.microsoft.playwright.JSHandle
    (^com.microsoft.playwright.JSHandle getProperty [_ ^String k]
      (case k
        "error" (reify com.microsoft.playwright.JSHandle (^Object jsonValue [_] nil))
        "nodes" arr-handle))
    (dispose [_] nil)))

(defn- fake-error-handle
  "A result object whose `error` property carries the script's diagnostic."
  [error-map]
  (reify com.microsoft.playwright.JSHandle
    (^com.microsoft.playwright.JSHandle getProperty [_ ^String k]
      (case k
        "error" (reify com.microsoft.playwright.JSHandle
                  (^Object jsonValue [_] (java.util.HashMap. ^java.util.Map error-map)))))
    (dispose [_] nil)))

(def ^:private one-boundary [{:q {:css ".boundary"}}])

(defn- found-page
  "A Page whose evaluateHandle counts calls and returns `arr-handle`."
  [calls arr-handle]
  (reify com.microsoft.playwright.Page
    (^boolean isClosed [_] false)
    (^com.microsoft.playwright.JSHandle evaluateHandle [_ ^String _script ^Object _arg]
      (swap! calls inc)
      arr-handle)))

(defn- browser-with [page members]
  (pw-browser/make-playwright-browser
   page (cond-> {:playwright nil :browser nil :context nil
                 :last-dialog (atom nil) :active-frame (atom nil)}
          members (assoc :members members))))

;; -----------------------------------------------------------------------------
;; The first-run download notice (sl-czeu) — the pure halves
;; -----------------------------------------------------------------------------

(def ^:private dry-run-sample
  "What the driver's `install --dry-run` prints (1.65.0, macOS arm64): a
   title line, the install location and the download urls, per build."
  (str "browser: chromium version 158.0.8127.18\n"
       "  Install location:    /Users/x/Library/Caches/ms-playwright/chromium-1254\n"
       "  Download url:        https://cdn.playwright.dev/dbazure/download/playwright/builds/chromium/1254/chromium-mac-arm64.zip\n"
       "  Download fallback 1: https://playwright.download.prss.microsoft.com/dbazure/download/playwright/builds/chromium/1254/chromium-mac-arm64.zip\n"
       "\n"
       "browser: ffmpeg\n"
       "  Install location:    /Users/x/Library/Caches/ms-playwright/ffmpeg-1013\n"
       "  Download url:        https://cdn.playwright.dev/dbazure/download/playwright/builds/ffmpeg/1013/ffmpeg-mac-arm64.zip\n"
       "\n"
       "browser: chrome version 140.0.7339.207\n"
       "  Install location:    <system>\n"
       "\n"))

(deftest download-notice-reads-the-drivers-own-install-locations
  (is (= ["/Users/x/Library/Caches/ms-playwright/chromium-1254"
          "/Users/x/Library/Caches/ms-playwright/ffmpeg-1013"]
         (#'pw-browser/install-locations dry-run-sample))
      "every Install location: line; a <system> location (a channel) is no download")
  (is (= [] (#'pw-browser/install-locations "")) "nothing the driver could say: nothing missing, no line")
  (is (= [] (#'pw-browser/install-locations nil))))

(deftest download-notice-fires-exactly-when-the-installers-marker-is-absent
  (let [locs (#'pw-browser/install-locations dry-run-sample)
        marked #{"/Users/x/Library/Caches/ms-playwright/chromium-1254/INSTALLATION_COMPLETE"}]
    (is (= ["/Users/x/Library/Caches/ms-playwright/ffmpeg-1013"]
           (#'pw-browser/missing-builds locs marked))
        "a directory without the marker is what the installer re-downloads")
    (is (= [] (#'pw-browser/missing-builds locs (constantly true))) "every build marked complete: silence")
    (is (= locs (#'pw-browser/missing-builds locs (constantly false))) "an empty cache: every build")))

(deftest download-notice-is-one-line-naming-the-cache
  (let [line (#'pw-browser/download-notice ["/Users/x/Library/Caches/ms-playwright/chromium-1254"
                                            "/Users/x/Library/Caches/ms-playwright/ffmpeg-1013"])]
    (is (not (str/includes? line "\n")))
    (is (str/starts-with? line "Playwright is downloading its browsers"))
    (is (str/includes? line "about 1.2 GB"))
    (is (str/includes? line "once per Playwright version"))
    (is (str/includes? line "into /Users/x/Library/Caches/ms-playwright"))))

(deftest download-is-skipped-exactly-when-the-library-skips-it
  (is (false? (#'pw-browser/skip-browser-download? {})))
  (is (true? (#'pw-browser/skip-browser-download? {"PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD" "1"})))
  (is (true? (#'pw-browser/skip-browser-download? {"PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD" ""})) "set at all skips, as in DriverJar")
  (is (false? (#'pw-browser/skip-browser-download? {"PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD" "0"})))
  (is (false? (#'pw-browser/skip-browser-download? {"PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD" "false"})))
  (is (true? (#'pw-browser/skip-browser-download? {"SELENIUM_REMOTE_URL" "http://grid:4444"}))))

(deftest download-notice-driver-api-is-where-the-pin-left-it
  ;; The two members the notice uses outside Playwright's public API, held
  ;; against the pinned jar so a re-pin that moves either goes red here, not
  ;; in a user's first run (the public com.microsoft.playwright.CLI calls the
  ;; same pair, then System.exit — unusable in-process).
  (let [driver (Class/forName "com.microsoft.playwright.impl.driver.Driver")
        ensure (.getMethod driver "ensureDriverInstalled" (into-array Class [java.util.Map Boolean]))
        pb (.getMethod driver "createProcessBuilder" (into-array Class []))]
    (is (java.lang.reflect.Modifier/isStatic (.getModifiers ensure)))
    (is (= driver (.getReturnType ensure)))
    (is (= ProcessBuilder (.getReturnType pb)))
    (is (= #{:ensure :process-builder} (set (keys (#'pw-browser/driver-api)))) "and driver-api sees both, so the notice runs on the pin")))

(deftest download-notice-steps-aside-for-a-driver-shaped-unlike-the-pin
  ;; sl-czeu R2 (the Chair's option A): a Playwright jar whose Driver class
  ;; is missing, or has only one of the two members, is left alone — no
  ;; driver claimed, no line, no install of ours — and the launch proceeds
  ;; to `Playwright.create()`, which installs browsers on its own as before.
  (let [driver-class "com.microsoft.playwright.impl.driver.Driver"
        members @#'pw-browser/driver-members]
    (testing "the lookup: the pinned jar resolves both members"
      (let [api (#'pw-browser/driver-api driver-class members)]
        (is (instance? java.lang.reflect.Method (:ensure api)))
        (is (instance? java.lang.reflect.Method (:process-builder api)))))
    (testing "the lookup: class missing → nil"
      (is (nil? (#'pw-browser/driver-api "com.microsoft.playwright.impl.driver.NoSuchDriver" members))))
    (testing "the lookup: one member missing (either one) → nil, nothing partial"
      (is (nil? (#'pw-browser/driver-api driver-class
                                         (assoc members :process-builder ["createProcessBuilder" [String]]))))
      (is (nil? (#'pw-browser/driver-api driver-class
                                         (assoc members :ensure ["ensureDriverInstalled" [java.util.Map]])))))
    (testing "the launch: with no api, ensure-browsers! claims nothing, prints nothing, and returns"
      (let [calls (atom [])
            err (java.io.StringWriter.)]
        (reset! @#'pw-browser/browsers-ensured? false)
        (with-redefs [pw-browser/driver-api (constantly nil)
                      pw-browser/driver-process! (fn [_api args _timeout & _] (swap! calls conj args) {:exit 0 :out ""})]
          (binding [*err* err]
            (#'pw-browser/ensure-browsers!)))
        (is (= [] @calls) "no dry run and no install: the driver singleton is never claimed")
        (is (= "" (str err)))
        (is (true? @@#'pw-browser/browsers-ensured?) "the once-per-JVM step is done; the launch goes on to Playwright.create")
        (reset! @#'pw-browser/browsers-ensured? false)))))

(deftest download-notice-never-prints-when-the-dry-run-cannot-say
  ;; Tower's question 3: a dry run that throws, or prints something the
  ;; parser does not know, is silence — and the install still runs, once,
  ;; with the same argument the library would have used.
  (let [run! (fn [dry-run-result]
               (let [calls (atom [])
                     err (java.io.StringWriter.)]
                 (reset! @#'pw-browser/browsers-ensured? false)
                 (with-redefs [pw-browser/driver-process!
                               (fn [_api args _timeout & _]
                                 (swap! calls conj args)
                                 (if (= ["install" "--dry-run"] args)
                                   (if (instance? Throwable dry-run-result)
                                     (throw dry-run-result)
                                     {:exit 0 :out dry-run-result})
                                   {:exit 0 :out ""}))]
                   (binding [*err* err]
                     (#'pw-browser/ensure-browsers!)))
                 (reset! @#'pw-browser/browsers-ensured? false)
                 {:calls @calls :err (str err)}))]
    (testing "the dry run throws: no line, the install runs"
      (let [{:keys [calls err]} (run! (ex-info "driver gone" {}))]
        (is (= [["install" "--dry-run"] ["install"]] calls))
        (is (= "" err))))
    (testing "the dry run prints something else: no line, the install runs"
      (let [{:keys [calls err]} (run! "Usage: playwright install [options] [browser...]\n")]
        (is (= [["install" "--dry-run"] ["install"]] calls))
        (is (= "" err))))
    (testing "the dry run names a build whose marker is absent: the one line, then the install"
      (let [{:keys [calls err]} (run! dry-run-sample)]
        (is (= [["install" "--dry-run"] ["install"]] calls))
        (is (= 1 (count (str/split-lines err))))
        (is (str/starts-with? err "Playwright is downloading its browsers (about 1.2 GB, once per Playwright version) into /Users/x/Library/Caches/ms-playwright"))))))

(defn- counting-found-page
  "A :found hop's whole driver surface, every call counted (sl-h8sx): the
   page's evaluateHandle, the result's getProperty/jsonValue/dispose, the
   nodes array's getProperties/dispose. Each of these is one message to the
   Playwright driver; asElement on a property handle is answered locally.
   `n` survivors."
  [counts n]
  (let [tick! (fn [k] (swap! counts update k (fnil inc 0)))
        props (java.util.LinkedHashMap.)]
    (dotimes [i n]
      (.put props (str i) (let [eh (fake-element-handle)]
                            (reify com.microsoft.playwright.JSHandle
                              (asElement [_] eh)
                              (dispose [_] (tick! :dispose))))))
    (let [arr (reify com.microsoft.playwright.JSHandle
                (getProperties [_] (tick! :getProperties) (java.util.LinkedHashMap. ^java.util.Map props))
                (dispose [_] (tick! :dispose)))
          err (reify com.microsoft.playwright.JSHandle
                (^Object jsonValue [_] (tick! :jsonValue) nil)
                (dispose [_] (tick! :dispose)))
          result (reify com.microsoft.playwright.JSHandle
                   (^com.microsoft.playwright.JSHandle getProperty [_ ^String k]
                     (tick! :getProperty)
                     (case k "error" err "nodes" arr))
                   (dispose [_] (tick! :dispose)))]
      (reify com.microsoft.playwright.Page
        (^boolean isClosed [_] false)
        (^com.microsoft.playwright.JSHandle evaluateHandle [_ ^String _script ^Object _arg]
          (tick! :evaluateHandle)
          result)))))

(deftest found-members-makes-a-fixed-number-of-driver-calls
  ;; sl-h8sx (Warden 0.5.8): the claim was "one browser round trip per hop";
  ;; what is true, and counted here, is ONE script per hop and a FIXED number
  ;; of driver messages, however many candidates survive.
  (let [count-for (fn [n]
                    (let [counts (atom {})
                          browser (browser-with (counting-found-page counts n) :found)
                          result (bp/query-all-pruned browser :document {:q {:css ".card"}} one-boundary)]
                      (is (= n (count result)))
                      @counts))
        one (count-for 1)
        fifty (count-for 50)]
    (is (= one fifty) "the same messages for 1 survivor as for 50")
    (is (= 1 (:evaluateHandle one)) "one script")
    (is (= 7 (reduce + (vals one))) (str "seven driver messages at document scope: " (pr-str one)))))

(deftest found-members-is-one-script
  (testing ":found (and a hand-built record that names no mode): ONE evaluateHandle for N candidates,
            ordered ElementHandles out, scrambled/artifact keys handled,
            array handle disposed"
    (let [[eh0 eh1 eh2] [(fake-element-handle) (fake-element-handle) (fake-element-handle)]
          ;; Scrambled insertion order + a `length` artifact: the unpack must
          ;; sort numerically and drop non-numeric keys silently.
          props (doto (java.util.LinkedHashMap.)
                  (.put "2" (fake-el-jshandle eh2))
                  (.put "length" (fake-el-jshandle nil))
                  (.put "0" (fake-el-jshandle eh0))
                  (.put "1" (fake-el-jshandle eh1)))
          calls (atom 0)
          disposed? (atom false)
          page (found-page calls (fake-result-handle (fake-array-handle props disposed?)))]
      (doseq [mode [nil :found]]           ;; nil ⇒ no mode named, no engine ⇒ :found
        (reset! calls 0) (reset! disposed? false)
        (let [browser (browser-with page mode)
              result (bp/query-all-pruned browser :document
                                          {:q {:css ".card"}} one-boundary)]
          (is (= 1 @calls) "exactly one script (evaluateHandle) per hop")
          (is (= [{:el eh0} {:el eh1} {:el eh2}] result)
              "numeric-sorted ElementHandles, artifact key dropped")
          (is (true? @disposed?) "the array JSHandle is disposed"))))))

(deftest found-members-loud-on-non-element-survivor
  (testing "a NUMERIC property that fails asElement throws, never silently drops"
    (let [props (doto (java.util.LinkedHashMap.)
                  (.put "0" (fake-el-jshandle nil)))
          page (found-page (atom 0) (fake-result-handle (fake-array-handle props (atom false))))
          browser (browser-with page :found)]
      (is (thrown-with-msg? clojure.lang.ExceptionInfo #"not a DOM element"
                            (bp/query-all-pruned browser :document
                                                 {:q {:css ".card"}} one-boundary))))))

(deftest found-members-reports-a-scope-that-has-left-the-page
  (testing "sl-g42r: a removed scope still answers querySelectorAll with its own
            removed children, so the script says the scope is gone — in the same
            call — and the hop is the named stale-member error"
    (let [calls (atom 0)
          page (found-page calls (fake-error-handle {"kind" "stale"}))
          browser (browser-with page :found)
          e (try (bp/query-all-pruned browser {:el (fake-element-handle)} {:q {:css ".card"}} one-boundary) nil
                 (catch clojure.lang.ExceptionInfo e e))]
      (is (= :browser/stale-member (:type (ex-data e))))
      (is (= :query-all-pruned (:op (ex-data e))))
      (is (= 1 @calls) "no extra round trip to find out")))
  (testing "the script asks only a real scope, and only the Playwright wrapper asks"
    (is (re-find #"args\[0\] && args\[0\]\.isConnected === false" prune/playwright-prune-script))
    (is (not (re-find #"isConnected" prune/etaoin-script))
        "WebDriver refuses a stale element passed as a script argument by itself")))

(deftest found-members-surfaces-the-scripts-locator-diagnostic
  (testing "sl-8c3l pin 3: a selector the browser could not parse comes back from
            the script as data and is thrown as :browser/locator-invalid with the
            kind, the value and the browser's message — the etaoin shape"
    (let [page (found-page (atom 0) (fake-error-handle {"kind" "xpath" "value" "//a["
                                                       "message" "SyntaxError: not a valid XPath expression."}))
          browser (browser-with page :found)
          e (try (bp/query-all-pruned browser :document {:q {:xpath "//a["}} one-boundary) nil
                 (catch clojure.lang.ExceptionInfo e e))
          d (ex-data e)]
      (is (= :browser/locator-invalid (:type d)))
      (is (= :xpath (:kind d)))
      (is (= "//a[" (:value d)))
      (is (re-find #"not a valid XPath" (:message d))))))

(deftest xpath-candidates-and-boundaries-ride-the-fused-script-as-json
  (testing "sl-8c3l: the script receives the candidate and the boundary set as
            JSON — any locator kind, one round trip"
    (let [seen (atom nil)
          page (reify com.microsoft.playwright.Page
                 (^boolean isClosed [_] false)
                 (^com.microsoft.playwright.JSHandle evaluateHandle [_ ^String _script ^Object arg]
                   (reset! seen (vec arg))
                   (fake-result-handle (fake-array-handle (java.util.LinkedHashMap.) (atom false)))))
          browser (browser-with page :found)]
      (is (= [] (bp/query-all-pruned browser :document {:q {:xpath ".//span"}}
                                     [{:q {:xpath ".//article"}} {:q {:testid "ad"}}])))
      (is (= [nil
              "{\"kind\":\"xpath\",\"value\":\".//span\"}"
              "[{\"kind\":\"xpath\",\"value\":\".//article\"},{\"kind\":\"css\",\"value\":\"[data-testid='ad']\"}]"]
             @seen)
          "scope nil at document; testid normalized to css; xpath untouched"))))

;; --- :current (sl-x7rw): one count call per hop, members by position -----------

(defn- nth-locator
  "A Locator standing for `.nth(i)` of the collection with selector `sel`
   under `parent` (a label, for equality in assertions)."
  [log parent sel i]
  (let [id [:nth parent sel i]]
    (swap! log update :made (fnil conj []) id)
    (reify com.microsoft.playwright.Locator
      (toString [_] (pr-str id)))))

(defn- collection-locator [log parent sel]
  (reify com.microsoft.playwright.Locator
    (^com.microsoft.playwright.Locator nth [_ ^int i] (nth-locator log parent sel i))))

(defn- current-page
  "A Page for the :current hop: `evaluate` is the count call (logged with its
   script and args, answering `answer`); `locator` hands out the collection."
  [log answer]
  (reify com.microsoft.playwright.Page
    (^boolean isClosed [_] false)
    (^Object evaluate [_ ^String script ^Object arg]
      (swap! log update :evaluates (fnil conj []) {:on :page :script script :arg (vec arg)})
      (java.util.HashMap. ^java.util.Map answer))
    (^com.microsoft.playwright.Locator locator [_ ^String sel]
      (swap! log update :locators (fnil conj []) [:page sel])
      (collection-locator log :page sel))))

(defn- current-scope
  "A scope Locator for the :current hop: its own `evaluate` is the count call."
  [log answer]
  (reify com.microsoft.playwright.Locator
    (^Object evaluate [_ ^String script ^Object arg]
      (swap! log update :evaluates (fnil conj []) {:on :scope :script script :arg (vec arg)})
      (java.util.HashMap. ^java.util.Map answer))
    (^Object evaluate [_ ^String script ^Object arg ^com.microsoft.playwright.Locator$EvaluateOptions o]
      (swap! log update :evaluates (fnil conj []) {:on :scope :script script :arg (vec arg) :timeout (.-timeout o)})
      (java.util.HashMap. ^java.util.Map answer))
    (^com.microsoft.playwright.Locator locator [_ ^String sel]
      (swap! log update :locators (fnil conj []) [:scope sel])
      (collection-locator log :scope sel))))

(defn- current-browser [page]
  (pw-browser/make-playwright-browser
   page {:playwright nil :browser nil :context nil
         :last-dialog (atom nil) :active-frame (atom nil)
         :members :current :prune-engine? true}))

(def ^:private card-selector
  "sl-prune={\"c\":{\"kind\":\"css\",\"value\":\".card\"},\"b\":[{\"kind\":\"css\",\"value\":\".boundary\"}]}")

(deftest current-members-is-one-round-trip-whatever-the-size
  (testing ":current: ONE evaluate per hop for 3 survivors and for 3000; no
            candidate is touched, no member is resolved"
    (doseq [n [0 3 3000]]
      (let [log (atom {})
            result (bp/query-all-pruned (current-browser (current-page log {"count" (int n)})) :document
                                        {:q {:css ".card"}} one-boundary)]
        (is (= 1 (count (:evaluates @log))) (str "one browser call for " n " members"))
        (is (= n (count result)))
        (is (= [[:page card-selector]] (:locators @log))
            "ONE collection Locator, whose selector is the engine's with the exact JSON body")
        (is (= (mapv (fn [i] [:nth :page card-selector i]) (range n)) (vec (:made @log)))
            "the members are .nth(0) … .nth(n-1) of that one collection, in order")
        (is (every? #(instance? com.microsoft.playwright.Locator (:el %)) result)
            "a :current member is a Locator, never a handle")))))

(deftest current-members-at-document-scope-runs-the-document-count-script
  (let [log (atom {})]
    (bp/query-all-pruned (current-browser (current-page log {"count" (int 1)})) :document
                         {:q {:xpath ".//span"}} [{:q {:xpath ".//article"}} {:q {:testid "ad"}}])
    (is (= [{:on :page
             :script prune/playwright-count-script-for-document
             :arg ["{\"kind\":\"xpath\",\"value\":\".//span\"}"
                   "[{\"kind\":\"xpath\",\"value\":\".//article\"},{\"kind\":\"css\",\"value\":\"[data-testid='ad']\"}]"]}]
           (:evaluates @log))
        "the same JSON arguments the :found script takes: any kind, testid normalized to css")))

(deftest current-members-inside-a-member-asks-the-scope-locator
  (testing "a second hop: the member from hop one runs the count script itself
            (Playwright resolves it and hands the element in) and the new
            collection is chained UNDER it — nothing is resolved on our side"
    (let [log (atom {})
          scope (current-scope log {"count" (int 2)})
          page (reify com.microsoft.playwright.Page (^boolean isClosed [_] false))
          result (bp/query-all-pruned (current-browser page) {:el scope} {:q {:css ".card"}} one-boundary)]
      (is (= [{:on :scope :script prune/playwright-count-script
               :arg ["{\"kind\":\"css\",\"value\":\".card\"}" "[{\"kind\":\"css\",\"value\":\".boundary\"}]"]}]
             (:evaluates @log)))
      (is (= [[:scope card-selector]] (:locators @log)))
      (is (= 2 (count result)))))
  (testing "the count call carries the step's time budget when one is bound"
    (let [log (atom {})
          scope (current-scope log {"count" (int 0)})]
      (binding [bp/*op-timeout-ms* 1234]
        (bp/query-all-pruned (current-browser (reify com.microsoft.playwright.Page (^boolean isClosed [_] false))) {:el scope}
                             {:q {:css ".card"}} one-boundary))
      (is (= [1234.0] (mapv :timeout (:evaluates @log)))))))

(deftest current-members-gives-the-same-error-as-found-for-the-same-input
  (testing "a selector the browser cannot parse: the count call returns the
            kernel's error map, thrown as the SAME :browser/locator-invalid
            data :found throws, and no Locator is made"
    (let [error {"kind" "xpath" "value" "//a[" "message" "SyntaxError: not a valid XPath expression."}
          thrown (fn [browser] (try (bp/query-all-pruned browser :document {:q {:xpath "//a["}} one-boundary) nil
                                    (catch clojure.lang.ExceptionInfo e e)))
          log (atom {})
          current (thrown (current-browser (current-page log {"error" (java.util.HashMap. ^java.util.Map error)})))
          found (thrown (browser-with (found-page (atom 0) (fake-error-handle error)) :found))]
      (is (= :browser/locator-invalid (:type (ex-data current))))
      (is (= (ex-data found) (ex-data current)))
      (is (= (ex-message found) (ex-message current)))
      (is (nil? (:locators @log)))))
  (testing "a locator kind pruning cannot use is refused by name BEFORE any call,
            under :current as under :found (a Playwright-only selector string is no
            longer special under :current)"
    (doseq [[candidate boundaries] [[{:q {:css ".card"}} [{:q {:weird "x"}}]]
                                    [{:q "text=Sign in"} one-boundary]]]
      (let [log (atom {})
            e (try (bp/query-all-pruned (current-browser (current-page log {"count" (int 1)})) :document candidate boundaries) nil
                   (catch clojure.lang.ExceptionInfo e e))]
        (is (= :browser/locator-unsupported (:type (ex-data e))) (pr-str candidate boundaries))
        (is (= {} @log) "no browser call")))))

(deftest current-members-needs-the-engine-and-says-so
  (testing ":current on a browser we did not launch with :current (no engine
            registered): a named error, before any browser call"
    (let [log (atom {})
          e (try (bp/query-all-pruned (browser-with (current-page log {"count" (int 1)}) :current) :document
                                      {:q {:css ".card"}} one-boundary) nil
                 (catch clojure.lang.ExceptionInfo e e))]
      (is (= :browser/prune-engine-missing (:type (ex-data e))))
      (is (re-find #":members :current needs a browser launched by ShiftLefter" (ex-message e)))
      (is (= {} @log)))))

(deftest the-engine-is-registered-at-launch-under-current-only
  (let [calls (atom [])
        pw (reify com.microsoft.playwright.Playwright
             (selectors [_]
               (reify com.microsoft.playwright.Selectors
                 (^void register [_ ^String name ^String script]
                   (swap! calls conj [name script])))))]
    (testing ":found: nothing is registered"
      (is (false? (pw-browser/register-prune-engine! pw :found)))
      (is (= [] @calls)))
    (testing ":current: the kernel is registered once, under the engine's name"
      (is (true? (pw-browser/register-prune-engine! pw :current)))
      (is (= [[prune/engine-name prune/playwright-engine]] @calls)))
    (testing "the default is :current, so a default launch registers the engine"
      (is (= :current pw-browser/default-members))
      (reset! calls [])
      (is (true? (pw-browser/register-prune-engine! pw pw-browser/default-members)))
      (is (= 1 (count @calls))))))

(deftest blank-boundary-stays-query-all-in-both-modes
  (testing "no boundary ⇒ native query-all (Locators), whichever mode is named"
    (let [l1 (reify com.microsoft.playwright.Locator)
          base (reify com.microsoft.playwright.Locator
                 (all [_] (java.util.Arrays/asList (object-array [l1]))))
          page (reify com.microsoft.playwright.Page
                 (^boolean isClosed [_] false)
                 (^com.microsoft.playwright.Locator locator [_ ^String _sel] base))]
      (doseq [mode [:found :current]]
        (is (= [{:el l1}]
               (bp/query-all-pruned (browser-with page mode) :document
                                    {:q {:css ".card"}} [])))))))

;; =============================================================================
;; Integration Tests (require live Playwright browser)
;; =============================================================================

(def ^:private live-playwright?
  (= "1" (System/getenv "SHIFTLEFTER_LIVE_PLAYWRIGHT")))

;; Shared browser instance for integration tests
(def ^:private test-browser (atom nil))

;; ZERO EXTERNAL NETWORK (sl-xwyp, Chair-ruled 2026-10-20): the live tests
;; open the BUNDLED fixture server — the sl-nart move that took the
;; examples off the-internet.herokuapp.com — or a data: URL, never a third
;; party. They used to open example.com and wait for its <h1>; that site
;; dropped the h1 and two tests timed out for 30 s each. The fixture pages
;; used: :login (GET /login — <title>Login</title>, <h1>Login</h1>) and
;; :catalog (GET /catalog — <title>Catalog</title>, <h1>Catalog</h1>),
;; served on 127.0.0.1 at an OS-assigned port.
(def ^:private fixture-base-url (atom nil))

(defn- fixture-url
  "Absolute URL of a fixture page: (fixture-url \"/login\")."
  [path]
  (str @fixture-base-url path))

(defn- integration-fixture [f]
  (if live-playwright?
    (let [{:keys [server port]} (fixture-server/start-server
                                 (fixture-server/build-handler {:pages [:login :catalog]}))
          browser (pw-browser/launch-playwright-browser {:headless true})]
      (try
        (reset! fixture-base-url (str "http://127.0.0.1:" port))
        (reset! test-browser browser)
        (f)
        (finally
          (pw-browser/close-playwright-browser browser)
          (reset! test-browser nil)
          (fixture-server/stop-server server)
          (reset! fixture-base-url nil))))
    (f)))

(use-fixtures :once integration-fixture)

(deftest playwright-launch-test
  (if live-playwright?
    (testing "PlaywrightBrowser launches and has valid page"
      (let [browser @test-browser]
        (is (some? browser))
        (is (some? (pw-browser/page-of browser)))
        (is (satisfies? bp/IBrowser browser))))
    (testing "skipped - no SHIFTLEFTER_LIVE_PLAYWRIGHT=1"
      (is true))))

(deftest playwright-navigation-test
  (if live-playwright?
    (testing "Navigate, get URL and title"
      (let [browser @test-browser]
        (bp/open-to! browser (fixture-url "/login"))
        (is (= (fixture-url "/login") (bp/get-url browser)))
        (is (= "Login" (bp/get-title browser)))))
    (testing "skipped - no SHIFTLEFTER_LIVE_PLAYWRIGHT=1"
      (is true))))

(deftest playwright-element-query-test
  (if live-playwright?
    (testing "Get text, visibility, element count"
      (let [browser @test-browser]
        (bp/open-to! browser (fixture-url "/login"))
        ;; the fixture's login page has exactly one h1: "Login"
        (is (= "Login" (bp/get-text browser {:q {:tag "h1"}})))
        (is (true? (bp/visible? browser {:q {:tag "h1"}})))
        (is (= 1 (bp/element-count browser {:q {:tag "h1"}})))))
    (testing "skipped - no SHIFTLEFTER_LIVE_PLAYWRIGHT=1"
      (is true))))

(deftest playwright-navigation-history-test
  (if live-playwright?
    (testing "Back and forward navigation"
      (let [browser @test-browser]
        (bp/open-to! browser (fixture-url "/login"))
        (bp/open-to! browser (fixture-url "/catalog"))
        (bp/go-back! browser)
        (is (= (fixture-url "/login") (bp/get-url browser)))
        (bp/go-forward! browser)
        (is (str/ends-with? (bp/get-url browser) "/catalog"))))
    (testing "skipped - no SHIFTLEFTER_LIVE_PLAYWRIGHT=1"
      (is true))))

(deftest playwright-window-size-test
  (if live-playwright?
    (testing "Set window size via viewport"
      (let [browser @test-browser]
        ;; Should not throw
        (bp/set-window-size! browser 800 600)
        (bp/maximize-window! browser)
        (is true "Window size operations completed without error")))
    (testing "skipped - no SHIFTLEFTER_LIVE_PLAYWRIGHT=1"
      (is true))))

(deftest playwright-scroll-test
  (if live-playwright?
    (testing "Scroll to element and positions"
      (let [browser @test-browser]
        (bp/open-to! browser (fixture-url "/login"))
        (bp/scroll-to! browser {:q {:tag "h1"}})
        (bp/scroll-to-position! browser :top)
        (bp/scroll-to-position! browser :bottom)
        (is true "Scroll operations completed without error")))
    (testing "skipped - no SHIFTLEFTER_LIVE_PLAYWRIGHT=1"
      (is true))))

(deftest playwright-refresh-test
  (if live-playwright?
    (testing "Page refresh preserves URL"
      (let [browser @test-browser]
        (bp/open-to! browser (fixture-url "/login"))
        (bp/refresh! browser)
        (is (= (fixture-url "/login") (bp/get-url browser)))))
    (testing "skipped - no SHIFTLEFTER_LIVE_PLAYWRIGHT=1"
      (is true))))

;; Parity counterpart of the etaoin query-all test: same heterogeneous fixture,
;; same expectations — query-all returns Nth MATCH (T2), not #root's 2nd child.
(def ^:private query-all-fixture-html
  (str "data:text/html,"
       "<div id='root'>"
       "<span class='ad'>A1</span>"
       "<span class='tweet'>T1</span>"
       "<span class='ad'>A2</span>"
       "<span class='tweet'>T2</span>"
       "<span class='tweet'>T3</span>"
       "</div>"))

(deftest playwright-query-all-test
  (if live-playwright?
    (let [browser @test-browser
          tweet (locators/resolve-locator {:css ".tweet"})]
      (bp/open-to! browser query-all-fixture-html)
      (testing "document scope finds all matches in order"
        (let [matches (bp/query-all browser :document tweet)]
          (is (= 3 (count matches)))
          (is (every? :el matches))
          (testing "handles round-trip via {:el}"
            (is (= "T1" (bp/get-text browser (nth matches 0))))
            (is (= "T2" (bp/get-text browser (nth matches 1)))
                "2nd MATCH is T2, not the :nth-child(2) element T1"))))
      (testing "scoped query within #root"
        (let [root (first (bp/query-all browser :document (locators/resolve-locator {:id "root"})))
              scoped (bp/query-all browser root (locators/resolve-locator {:css ".tweet"}))]
          (is (= 3 (count scoped)))
          (is (= "T3" (bp/get-text browser (last scoped)))))))
    (testing "skipped - no SHIFTLEFTER_LIVE_PLAYWRIGHT=1"
      (is true))))

;; -----------------------------------------------------------------------------
;; sl-8mfn — get-text is the RENDERED text (innerText), never script source
;; -----------------------------------------------------------------------------

(defn- text-locator
  "A Locator whose rendered text and raw DOM text differ the way an inline
   <script> makes them differ."
  [rendered raw]
  (reify com.microsoft.playwright.Locator
    (^String innerText [_] rendered)
    (^String innerText [_ ^com.microsoft.playwright.Locator$InnerTextOptions _o] rendered)
    (^String textContent [_] raw)
    (^String textContent [_ ^com.microsoft.playwright.Locator$TextContentOptions _o] raw)
    ;; sl-8d30: the read is one evaluate (shown? innerText : ""); this
    ;; element is shown, so it answers its innerText.
    (^Object evaluate [_ ^String _script] rendered)
    (^Object evaluate [_ ^String _script ^Object _arg ^com.microsoft.playwright.Locator$EvaluateOptions _o] rendered)))

(deftest get-text-reads-rendered-text-not-script-source
  ;; The sl-a1qi console fixture: <h1>Console fixture</h1> plus an inline
  ;; <script> with three console.* calls. WebDriver's Get Element Text gave
  ;; "Console fixture"; textContent gave the h1 AND the script source, so
  ;; `should see 'console.log'` passed on this backend against text nobody
  ;; saw rendered.
  (let [rendered "Console fixture"
        raw (str "Console fixtureconsole.log('sl-a1qi console.log line');"
                 "console.warn('sl-a1qi console.warn line');"
                 "console.error('sl-a1qi console.error line');")
        loc (text-locator rendered raw)
        page (reify com.microsoft.playwright.Page
               (^boolean isClosed [_] false)
               (^com.microsoft.playwright.Locator locator [_ ^String _sel] loc))
        browser (browser-with page nil)]
    (testing "a query target reads innerText"
      (is (= rendered (bp/get-text browser {:q {:tag "body"}}))))
    (testing "a handle target reads innerText too (same normalizer)"
      (is (= rendered (bp/get-text browser {:el loc}))))))

(deftest playwright-get-text-excludes-script-and-style-live
  (if live-playwright?
    (testing "a real page: body text is the rendered h1 only — no <script>/<style> source, no hidden node"
      (let [browser @test-browser
            html (str "<!doctype html><html><head><style>.x{color:red}</style></head>"
                      "<body><h1>Console fixture</h1>"
                      "<script>console.log('sl-a1qi console.log line');</script>"
                      "<p hidden>never rendered</p></body></html>")]
        (bp/open-to! browser (str "data:text/html,"
                                   ;; a data: URL keeps `+` literal — encode spaces as %20
                                   (str/replace (java.net.URLEncoder/encode html "UTF-8") "+" "%20")))
        (let [text (bp/get-text browser {:q {:tag "body"}})]
          (is (= "Console fixture" text))
          (is (not (str/includes? text "console.log")))
          (is (not (str/includes? text "never rendered"))))))
    (testing "skipped - no SHIFTLEFTER_LIVE_PLAYWRIGHT=1"
      (is true))))
