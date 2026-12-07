(ns shiftlefter.webdriver.playwright.window-by-address-test
  "sl-9cjbd, without a browser: a window named by its address. The shared
   rule (`bp/window-rule-fits?`), the one attempt the Playwright record
   makes (`switch-to-window-at!`), and the two things `current-page` decides
   — a window chosen by its address is looked up again once it has closed,
   and an attached app with several windows open and none chosen is refused
   instead of guessed at. Pages and the context are reified; the pump (a
   cookie read) is stubbed. The WebDriver record's refusal and the costume
   wrapper's pass-through are here too. The live pair is
   window_by_address_live_e2e_test."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.browser.errors :as errors]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.costume.browser :as cbrowser]
            [shiftlefter.webdriver.etaoin.browser :as eb]
            [shiftlefter.webdriver.playwright.browser :as pwb])
  (:import [com.microsoft.playwright BrowserContext Page]))

;; -----------------------------------------------------------------------------
;; The rule
;; -----------------------------------------------------------------------------

(def ^:private main "http://app.local/index.html#/")
(def ^:private settings "http://app.local/index.html#/settings")
(def ^:private panel "http://app.local/index.html#/overlay/devices/7/panel?mode=compact")
(def ^:private hidden "http://app.local/index.html#/browser-window")
(def ^:private feed "http://app.local/index.html#/command-feed")

(deftest the-rule-is-contains-or-a-regex-found-in-the-address
  (testing "contains"
    (is (bp/window-rule-fits? {:contains "/panel"} panel))
    (is (bp/window-rule-fits? {:contains "mode=compact"} panel) "the query string is part of the address")
    (is (not (bp/window-rule-fits? {:contains "/panel"} main)))
    (is (not (bp/window-rule-fits? {:contains "/Panel"} panel)) "case matters")
    (is (bp/window-rule-fits? {:contains ""} main) "an empty text fits every address"))
  (testing "a regex is searched for, and anchors hold"
    (is (bp/window-rule-fits? {:matches "devices/\\d+/panel"} panel))
    (is (bp/window-rule-fits? {:matches "#/(settings|login)?$"} main))
    (is (bp/window-rule-fits? {:matches "#/(settings|login)?$"} settings))
    (is (not (bp/window-rule-fits? {:matches "#/(settings|login)?$"} hidden)))
    (is (not (bp/window-rule-fits? {:matches "^#/"} main)) "^ is the start of the whole address"))
  (testing "neither key fits nothing; a nil address is the empty one"
    (is (not (bp/window-rule-fits? {} main)))
    (is (not (bp/window-rule-fits? {:contains "x"} nil))))
  (testing "the ones that fit, in order"
    (is (= [main settings] (bp/addresses-fitting {:matches "#/(settings|login)?$"} [main panel settings feed])))
    (is (= [] (bp/addresses-fitting {:contains "/login"} [main panel])))))

(deftest guessing-is-refused-only-among-several
  (is (nil? (bp/guess-refusal [])))
  (is (nil? (bp/guess-refusal [main])))
  (is (= {:open 2 :addresses [main panel]} (bp/guess-refusal [main panel])))
  (is (= {:open 3 :addresses [main main main]} (bp/guess-refusal [main main main]))
      "three windows at one address are still three"))

(deftest the-messages-name-the-rule-and-every-open-address
  (let [e (errors/no-window-matches :switch-to-window-at! {:contains "/login"} [main panel])]
    (is (= (str "switch-to-window-at! — no open window's address contains '/login'; open windows: "
                main ", " panel)
           (ex-message e)))
    (is (errors/window-not-found-yet? e)))
  (let [e (errors/no-window-matches :switch-to-window-at! {:matches "x$"} [])]
    (is (str/ends-with? (ex-message e) "matches /x$/; open windows: none")))
  (let [e (errors/several-windows-match :switch-to-window-at! {:matches "#/"} [main panel] [main panel])]
    (is (str/includes? (ex-message e) "2 open windows have an address that matches /#//"))
    (is (str/includes? (ex-message e) "make the rule narrower"))
    (is (errors/window-not-found-yet? e)))
  (let [e (errors/window-not-chosen :current-page (bp/guess-refusal [main panel hidden feed]))]
    (is (= :browser/window-not-chosen (:type (ex-data e))))
    (is (str/includes? (ex-message e) (str "the app has 4 windows open: " main ", " panel ", " hidden ", " feed)))
    (is (str/includes? (ex-message e) "say which with 'switches to the window whose address contains ...'"))
    (is (not (errors/window-not-found-yet? e)) "a refusal, never waited on")))

;; -----------------------------------------------------------------------------
;; The Playwright record
;; -----------------------------------------------------------------------------

(defn- page
  "A Page at `address` (an atom, so it can navigate) that can be closed and
   notes when it is raised."
  [address closed? raised]
  (reify Page
    (isClosed [_] @closed?)
    (url [_] @address)
    (title [_] "the app")
    (bringToFront [this] (swap! raised conj this) nil)))

(defn- open-page
  ([address] (open-page address (atom [])))
  ([address raised] (page (atom address) (atom false) raised)))

(defn- context-of-pages [pages]
  (reify BrowserContext
    ;; the address read's round trip (`round-trip!`) is a cookie read
    (^java.util.List cookies [_ ^String _url] [])
    (pages [_] (java.util.ArrayList. ^java.util.Collection (vec @pages)))))

(defn- browser-on
  "A PlaywrightBrowser over the context's `pages` (an atom), whose first
   page is the current one; `more` is merged into its pw-context."
  ([pages] (browser-on pages {}))
  ([pages more]
   (pwb/make-playwright-browser
    (first @pages)
    (merge {:playwright nil :browser nil :context (context-of-pages pages)} more))))

(defmacro ^:private pumped [& body]
  `(with-redefs [pwb/pump-events! (fn [_#] nil)] ~@body))

(defn- thrown [f] (try (f) nil (catch clojure.lang.ExceptionInfo e e)))

(deftest one-attempt-switches-to-the-one-window-that-fits
  (pumped
   (let [raised (atom [])
         a (open-page main raised) b (open-page panel raised) c (open-page feed raised)
         pages (atom [a b c])
         browser (browser-on pages)]
     (testing "it becomes the page every call goes to, and is raised"
       (is (identical? browser (bp/switch-to-window-at! browser {:contains "/panel"})))
       (is (identical? b (pwb/page-of browser)))
       (is (= panel (bp/get-url browser)))
       (is (= [b] @raised)))
     (testing "no window fits: not yet, and the current window is unchanged"
       (let [e (thrown #(bp/switch-to-window-at! browser {:contains "/login"}))]
         (is (= :browser/no-window-matches (:type (ex-data e))))
         (is (= [main panel feed] (:addresses (ex-data e))))
         (is (identical? b (pwb/page-of browser)))))
     (testing "several fit: not yet, none chosen"
       (let [e (thrown #(bp/switch-to-window-at! browser {:matches "#/"}))]
         (is (= :browser/several-windows-match (:type (ex-data e))))
         (is (= [main panel feed] (:fitting (ex-data e))))
         (is (identical? b (pwb/page-of browser)))))
     (testing "it works from a closed current window (it is a way out of one)"
       (reset! pages [a c])
       (let [closed-first (page (atom panel) (atom true) raised)
             browser (pwb/make-playwright-browser
                      closed-first {:playwright nil :browser nil :context (context-of-pages pages)})]
         (bp/switch-to-window-at! browser {:contains "/command-feed"})
         (is (identical? c (pwb/page-of browser))))))))

(deftest a-window-chosen-by-address-is-found-again-after-it-closes
  (pumped
   (let [main-page (open-page main)
         closed? (atom false)
         first-panel (page (atom panel) closed? (atom []))
         pages (atom [main-page first-panel])
         browser (browser-on pages)]
     (bp/switch-to-window-at! browser {:contains "/panel"})
     (is (identical? first-panel (pwb/page-of browser)))
     (testing "the app closes the window and makes it again: the next call is on the new one"
       (let [second-panel (open-page panel)]
         (reset! closed? true)
         (reset! pages [main-page second-panel])
         (is (= panel (bp/get-url browser)))
         (is (identical? second-panel (pwb/page-of browser)))))
     (testing "closed with none that fits: window-closed, naming the rule and the open addresses"
       (let [closed? (atom false)
             p (page (atom panel) closed? (atom []))
             pages (atom [main-page p])
             browser (browser-on pages)]
         (bp/switch-to-window-at! browser {:contains "/panel"})
         (reset! closed? true)
         (reset! pages [main-page])
         (let [e (thrown #(bp/get-url browser))]
           (is (= :browser/window-closed (:type (ex-data e))))
           (is (errors/window-gone? e))
           (is (str/includes? (ex-message e) "the window chosen by its address (contains '/panel') is closed"))
           (is (str/includes? (ex-message e) (str "no open windows fit that now; open windows: " main))))))
     (testing "closed with two that fit: window-closed too, never a guess"
       (let [closed? (atom false)
             p (page (atom panel) closed? (atom []))
             pages (atom [main-page p])
             browser (browser-on pages)]
         (bp/switch-to-window-at! browser {:contains "/panel"})
         (reset! closed? true)
         (reset! pages [main-page (open-page panel) (open-page panel)])
         (let [e (thrown #(bp/get-url browser))]
           (is (= :browser/window-closed (:type (ex-data e))))
           (is (= 2 (count (:fitting (ex-data e)))))
           (is (str/includes? (ex-message e) "2 open windows fit that now"))))))))

(deftest the-lookup-waits-within-the-budget-the-step-bound
  (pumped
   (let [main-page (open-page main)
         closed? (atom false)
         p (page (atom panel) closed? (atom []))
         pages (atom [main-page p])
         browser (browser-on pages)
         remade (open-page panel)]
     (bp/switch-to-window-at! browser {:contains "/panel"})
     (reset! closed? true)
     (reset! pages [main-page])
     (testing "no budget bound: one look"
       (is (= :browser/window-closed (:type (ex-data (thrown #(bp/get-url browser)))))))
     (testing "a budget bound: the window made 150 ms later is found"
       (let [maker (future (Thread/sleep 150) (reset! pages [main-page remade]))]
         (binding [bp/*op-timeout-ms* 3000]
           (is (= panel (bp/get-url browser))))
         @maker
         (is (identical? remade (pwb/page-of browser))))))))

(deftest while-open-the-chosen-window-stays-whatever-its-address-becomes
  (pumped
   (let [address (atom main)
         main-page (page address (atom false) (atom []))
         pages (atom [main-page (open-page panel)])
         browser (browser-on pages)]
     (bp/switch-to-window-at! browser {:matches "#/$"})
     (reset! address settings)
     (is (= settings (bp/get-url browser)) "the rule is read only after a close")
     (is (identical? main-page (pwb/page-of browser))))))

(deftest a-switch-by-handle-forgets-the-rule
  (pumped
   (let [main-page (open-page main)
         closed? (atom false)
         p (page (atom panel) closed? (atom []))
         other (open-page feed)
         pages (atom [main-page p other])
         browser (browser-on pages)]
     (bp/switch-to-window-at! browser {:contains "/panel"})
     (bp/switch-to-window! browser other)
     (bp/switch-to-window! browser p)
     (reset! closed? true)
     (reset! pages [main-page other (open-page panel)])
     (let [e (thrown #(bp/get-url browser))]
       (is (= :browser/window-closed (:type (ex-data e))))
       (is (nil? (:rule (ex-data e))) "the plain window-closed: no rule is remembered")))))

(deftest an-attached-app-with-several-windows-and-none-chosen-is-refused
  (pumped
   (let [attached {:attached? true :choose-window? true}]
     (testing "several open: every call is refused at once, with every address"
       (let [pages (atom [(open-page main) (open-page panel) (open-page hidden) (open-page feed)])
             browser (browser-on pages attached)
             e (thrown #(bp/get-url browser))]
         (is (= :browser/window-not-chosen (:type (ex-data e))))
         (is (= 4 (:open (ex-data e))))
         (is (= [main panel hidden feed] (:addresses (ex-data e))))
         (is (= :browser/window-not-chosen (:type (ex-data (thrown #(pwb/page-of browser)))))
             "page-of agrees")
         (is (= :browser/window-not-chosen
                (:type (ex-data (thrown #(bp/press-key! browser "a")))))
             "an action too")))
     (testing "a switch by address chooses; steps run from then on"
       (let [pages (atom [(open-page main) (open-page panel)])
             browser (browser-on pages attached)]
         (bp/switch-to-window-at! browser {:contains "/panel"})
         (is (= panel (bp/get-url browser)))))
     (testing "a switch by handle chooses too (switches to the next window)"
       (let [second-page (open-page panel)
             pages (atom [(open-page main) second-page])
             browser (browser-on pages attached)]
         (bp/switch-to-window! browser second-page)
         (is (= panel (bp/get-url browser)))))
     (testing "exactly one open: steps run on it"
       (let [pages (atom [(open-page main)])
             browser (browser-on pages attached)]
         (is (= main (bp/get-url browser)))))
     (testing "exactly one open and it is not the page the connect took: steps run on the open one"
       (let [first-page (page (atom hidden) (atom true) (atom []))
             only (open-page main)
             pages (atom [first-page])
             browser (browser-on pages attached)]
         (reset! pages [only])
         (is (= main (bp/get-url browser)))
         (is (identical? only (pwb/page-of browser)))))
     (testing "one open, then a second opens before any switch: refused from then on"
       (let [pages (atom [(open-page main)])
             browser (browser-on pages attached)]
         (is (= main (bp/get-url browser)))
         (swap! pages conj (open-page panel))
         (is (= :browser/window-not-chosen (:type (ex-data (thrown #(bp/get-url browser))))))))
     (testing "none open: the plain window-closed"
       (let [pages (atom [(open-page main)])
             browser (browser-on pages attached)]
         (reset! pages [])
         (is (= :browser/window-closed (:type (ex-data (thrown #(bp/get-url browser)))))))))))

(deftest a-browser-that-is-not-an-attached-app-still-takes-its-first-page
  (pumped
   (testing "a launched browser, and a costume attach (:attached? without :choose-window?)"
     (doseq [more [{} {:attached? true} {:attached? true :choose-window? false}]]
       (let [pages (atom [(open-page main) (open-page panel) (open-page feed)])
             browser (browser-on pages more)]
         (is (= main (bp/get-url browser)) (pr-str more)))))))

;; -----------------------------------------------------------------------------
;; The WebDriver record and the costume wrapper
;; -----------------------------------------------------------------------------

(deftest the-webdriver-backend-refuses-by-name-without-touching-the-driver
  ;; The driver map names a session nothing listens on: any request would
  ;; throw a transport error, not this refusal.
  (let [browser (eb/->EtaoinBrowser {:session "s"} (atom []))
        e (thrown #(bp/switch-to-window-at! browser {:contains "/panel"}))]
    (is (= :browser/window-by-address-unsupported (:type (ex-data e))))
    (is (= {:contains "/panel"} (:rule (ex-data e))))
    (is (= (str "switch-to-window-at! — switching to a window by its address is Playwright-only;"
                " set :adapter :playwright on the interface")
           (ex-message e)))
    (is (not (errors/window-not-found-yet? e)) "the step does not wait on it")))

(deftest the-costume-wrapper-passes-the-rule-through
  (pumped
   (let [second-page (open-page panel)
         pages (atom [(open-page main) second-page])
         inner (browser-on pages)
         worn (cbrowser/make-costume-browser inner :alice (fn [] inner))]
     (is (identical? worn (bp/switch-to-window-at! worn {:contains "/panel"})))
     (is (identical? second-page (pwb/page-of inner))))))
