(ns shiftlefter.webdriver.playwright.dialogs-test
  "sl-dopi (Warden 0.5.8), without a browser: Playwright's alert actions
   with no dialog open fail with WebDriver's own `no such alert`, and a
   dialog whose page has closed is none — forgotten, never answered. The
   pump (`pump-events!`, a cookie read) is stubbed. The live pair is
   stepdefs/alert_none_e2e_test."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.browser.errors :as errors]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.webdriver.playwright.browser :as pwb])
  (:import [com.microsoft.playwright Dialog Locator Page Response]))

(defn- page [closed?] (reify Page (isClosed [_] @closed?)))

(defn- dialog [log pg]
  (reify Dialog
    (^void accept [_] (swap! log conj :accept))
    (^void dismiss [_] (swap! log conj :dismiss))
    (message [_] "Are you sure?")
    (page [_] pg)))

(defn- browser-with [last-dialog]
  (pwb/make-playwright-browser
   (page (atom false))
   {:playwright nil :browser nil :context nil
    :last-dialog last-dialog :active-frame (atom nil)}))

(defmacro ^:private pumped [& body]
  `(with-redefs [pwb/pump-events! (fn [_#] nil)] ~@body))

(defn- thrown [f] (try (f) nil (catch clojure.lang.ExceptionInfo e e)))

(deftest no-dialog-open-is-no-such-alert-for-both-actions
  (pumped
   (doseq [[op f] [[:accept-alert! bp/accept-alert!] [:dismiss-alert! bp/dismiss-alert!]]]
     (testing (name op)
       (let [e (thrown #(f (browser-with (atom nil))))]
         (is (some? e) "the action fails, as on WebDriver")
         (is (= "no such alert" (errors/webdriver-error-code e))))))
   (testing "the read still answers nil (sl-fgh0's reading for 'none')"
     (is (nil? (bp/get-alert-text (browser-with (atom nil))))))))

(deftest an-open-dialog-is-answered-once-and-forgotten
  (pumped
   (let [log (atom []) d (atom nil)]
     (reset! d (dialog log (page (atom false))))
     (let [b (browser-with d)]
       (is (= "Are you sure?" (bp/get-alert-text b)))
       (bp/accept-alert! b)
       (is (= [:accept] @log))
       (is (nil? @d) "forgotten once answered")
       (is (= "no such alert" (errors/webdriver-error-code (thrown #(bp/dismiss-alert! b))))
           "a second action finds none")))))

(deftest a-dialog-whose-page-closed-is-none
  (pumped
   (let [log (atom []) closed? (atom true) d (atom nil)]
     (reset! d (dialog log (page closed?)))
     (let [b (browser-with d)]
       (is (nil? (bp/get-alert-text b)) "it cannot satisfy `should see an alert`")
       (is (nil? @d) "and is forgotten")
       (reset! d (dialog log (page closed?)))
       (is (= "no such alert" (errors/webdriver-error-code (thrown #(bp/accept-alert! b)))))
       (is (= [] @log) "never answered")))))

;; -----------------------------------------------------------------------------
;; sl-hlvv (the Chair's option B): a step beside an open dialog dismisses it
;; and fails `unexpected alert open`, as WebDriver does — never a hang.
;; -----------------------------------------------------------------------------

(defn- page-with
  "A Page double: `calls` logs what reached it; `title-fn` / `count-fn` run
   inside the page's title read and its Locator's count (a dialog can be
   made to arrive there, as it does mid-call)."
  [calls {:keys [title-fn count-fn click-fn] :or {title-fn (fn [] "Timers") count-fn (fn [] 1) click-fn (fn [] nil)}}]
  (let [loc (reify Locator
              (^int count [_] (swap! calls conj :count) (int (count-fn)))
              (^void click [_] (swap! calls conj :click) (click-fn)))]
    (reify Page
      (isClosed [_] false)
      (^Locator locator [_ ^String _sel] loc)
      (^String title [_] (swap! calls conj :title) (title-fn))
      (^Response navigate [_ ^String _url] (swap! calls conj :navigate) nil))))

(defn- dialog-on
  ([log pg text] (dialog-on log pg text "alert"))
  ([log pg text kind]
   (reify Dialog
     (^void accept [_] (swap! log conj :accept))
     (^void dismiss [_] (swap! log conj :dismiss))
     (message [_] text)
     (type [_] kind)
     (page [_] pg))))

(defn- browser-on [pg last-dialog]
  (pwb/make-playwright-browser
   pg {:playwright nil :browser nil :context nil :last-dialog last-dialog :active-frame (atom nil)}))

;; Looked up at run time, not compiled against, so the red run on the old
;; source fails on behavior rather than refusing to load.
(defn- listener [b]
  (if-let [on-dialog (ns-resolve 'shiftlefter.webdriver.playwright.browser 'on-dialog)]
    (on-dialog (:pw-context b))
    (let [d (:last-dialog (:pw-context b))]
      ;; the old listener: keep every dialog
      (reify java.util.function.Consumer (accept [_ x] (reset! d x))))))

(defn- postures []
  (some-> (ns-resolve 'shiftlefter.webdriver.playwright.browser 'call-postures) deref))

(defn- unexpected? [e text]
  (and (some? e)
       (= "unexpected alert open" (errors/webdriver-error-code e))
       (str/includes? (ex-message e) (str "unexpected alert open: {Alert text : " text "}"))
       (= text (get-in (ex-data e) [:raw :response :value :data :text]))))

(deftest a-dialog-already-open-is-dismissed-and-the-op-fails-without-reaching-the-page
  (pumped
   (doseq [[label f] [["element-count (a read)" #(bp/element-count % {:q {:css "#x"}})]
                      ["get-title (a read)" bp/get-title]
                      ["get-url (a read)" bp/get-url]
                      ["click! (an action)" #(bp/click! % {:q {:css "#x"}})]
                      ["open-to! (an action)" #(bp/open-to! % "http://x/")]]]
     (testing label
       (let [calls (atom []) log (atom []) d (atom nil)
             pg (page-with calls {})
             b (browser-on pg d)]
         (reset! d (dialog-on log pg "Later!"))
         (let [e (thrown #(f b))]
           (is (unexpected? e "Later!") (pr-str (some-> e ex-message)))
           (is (= [:dismiss] @log) "dismissed once")
           (is (nil? @d) "and forgotten: a later alert step finds none")
           (is (= [] @calls) "the page was never reached")))))))

(deftest the-alert-steps-and-the-window-walk-are-exempt
  (pumped
   (let [calls (atom []) log (atom []) d (atom nil)
         pg (page-with calls {})
         b (browser-on pg d)]
     (reset! d (dialog-on log pg "Later!"))
     (is (= "Later!" (bp/get-alert-text b)) "should see an alert reads it")
     (bp/accept-alert! b)
     (is (= [:accept] @log) "accepts the alert answers it — the guard never blocks it"))))

(deftest a-dialog-on-another-window-is-left-alone
  ;; sl-dopi's errata stands: a step on window A while a popup holds an alert
  (pumped
   (let [calls (atom []) log (atom []) d (atom nil)
         pg (page-with calls {})
         b (browser-on pg d)]
     (reset! d (dialog-on log (page (atom false)) "From the popup"))
     (is (= 1 (bp/element-count b {:q {:css "#x"}})))
     (is (= [] @log))
     (is (some? @d) "kept for the alert steps"))))

(deftest a-dialog-arriving-during-a-read-is-dismissed-by-the-listener-and-the-read-fails
  (pumped
   (doseq [[label opts f] [["element-count: Locator.count takes no timeout" :count-fn #(bp/element-count % {:q {:css "#x"}})]
                           ["get-title: Page.title takes none either" :title-fn bp/get-title]]]
     (testing label
       (let [calls (atom []) log (atom []) d (atom nil)
             b-cell (atom nil) pg-cell (atom nil)
             arrive! (fn [] (.accept (listener @b-cell) (dialog-on log @pg-cell "Later!")) 1)
             pg (page-with calls {opts (fn [] (arrive!) (if (= opts :title-fn) "Timers" 1))})
             _ (reset! pg-cell pg)
             b (reset! b-cell (browser-on pg d))
             e (thrown #(f b))]
         (is (unexpected? e "Later!") (pr-str (some-> e ex-message)))
         (is (= [:dismiss] @log) "the listener dismissed it, so the call could return")
         (is (nil? @d) "never left for a later alert step"))))))

(deftest a-dialog-an-action-opens-stays-open-for-the-alert-steps
  (pumped
   (let [calls (atom []) log (atom []) d (atom nil)
         b-cell (atom nil) pg-cell (atom nil)
         pg (page-with calls {:click-fn #(.accept (listener @b-cell) (dialog-on log @pg-cell "Are you sure?"))})
         _ (reset! pg-cell pg)
         b (reset! b-cell (browser-on pg d))]
     (bp/click! b {:q {:css "#delete"}})
     (is (= [] @log) "not dismissed: the click meant to open it")
     (is (= "Are you sure?" (bp/get-alert-text b)) "should see an alert sees it"))))

(deftest a-dialog-with-no-guarded-call-is-kept-as-before
  (let [log (atom []) d (atom nil) pg (page (atom false))
        b (browser-on pg d)]
    (.accept (listener b) (dialog-on log pg "Later!"))
    (is (= [] @log))
    (is (some? @d))))

(deftest a-beforeunload-dialog-is-accepted-at-once-and-never-kept
  ;; Tower's C1: the page is left, as ChromeDriver does — held, it blocked
  ;; the navigation for Playwright's 30 s (measured, run 1b)
  (doseq [guarded? [false true]]
    (testing (if guarded? "during a guarded read" "with no call guarded")
      (let [log (atom []) d (atom nil) pg (page (atom false))
            b (browser-on pg d)
            arrive! #(.accept (listener b) (dialog-on log pg "" "beforeunload"))]
        (if guarded?
          (pumped (is (= 1 (bp/element-count (browser-on (page-with (atom []) {:count-fn (fn [] (arrive!) 1)}) d)
                                             {:q {:css "#x"}}))))
          (arrive!))
        (is (= [:accept] @log))
        (is (nil? @d) "never left for the alert steps")))))

(defn- record-guard-ops
  "Every op keyword the record's methods name to `guard` or to the dialog
   helpers, read off the source."
  []
  (let [src (slurp "src/shiftlefter/webdriver/playwright/browser.clj")
        a (str/index-of src "(defrecord PlaywrightBrowser [first-page pw-context]")
        b (str/index-of src "  ;; Factory" a)]
    (set (map (comp keyword second)
              (re-seq #"\((?:guard|with-dialog-posture pw-context) :([a-z!?/-]+)" (subs src a b))))))

(deftest every-method-has-one-posture-in-one-table
  ;; Tower's C4 on sl-hlvv: the table is the one place, the seed of the
  ;; per-backend manifest of what the framework inserts around a method
  (is (= (set (keys (postures))) (record-guard-ops))
      "every op the record guards has a posture, and the table names no other")
  (is (every? #{:read :action :exempt} (map :posture (vals (postures)))))
  (is (= #{:accept-alert! :dismiss-alert! :get-alert-text
           :switch-to-next-window! :list-windows :switch-to-window!
           ;; sl-9cjbd: reads addresses only (`Page.url()`, local), so it
           ;; enters no page's script world and meets no dialog
           :switch-to-window-at!}
         (set (keep (fn [[k v]] (when (= :exempt (:posture v)) k)) (postures))))
      "widening the exempt set is a design decision: say why on the bead"))
