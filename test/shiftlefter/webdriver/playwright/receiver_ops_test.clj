(ns shiftlefter.webdriver.playwright.receiver-ops-test
  "Every IBrowser operation that takes an element, run against BOTH things a
   target's :el can be on the Playwright backend — a Locator, or an
   ElementHandle (a member of a :found pruned collection and everything found
   beneath one, sl-tnx) — with the step's per-op budget bound and unbound
   (sl-pbrc).

   Why this exists: sl-k22l made every operation pass an options object
   carrying the step budget, always the Locator flavour. ElementHandle has
   its own options classes and, for some reads, none; ten operations on a
   pruned member then died on a cast in every step, and nothing in the unit
   run operated on a handle at all.

   The receivers are java.lang.reflect.Proxy instances of the REAL
   com.microsoft.playwright interfaces, with no signature written down
   here: the adapter's reflective calls resolve against whatever overloads
   and options classes the pinned Playwright jar declares, so a re-pin that
   moves one turns this red in the unit run, with no browser.

   The table is checked against the protocol's own method list: an
   operation added to IBrowser without a row here (or a place in one of the
   two other sets) fails `every-protocol-operation-is-accounted-for`."
  (:require [clojure.set :as set]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.webdriver.playwright.browser :as pw-browser])
  (:import [java.lang.reflect InvocationHandler Method Proxy]))

;; -----------------------------------------------------------------------------
;; Recording proxies of the real interfaces
;; -----------------------------------------------------------------------------

(declare stub)

;; sl-t0h4: what every int-returning call (Locator.count) answers
(def ^:dynamic *count* 1)

(def ^:dynamic *connected*
  "What a stubbed element answers to `evaluate` — the adapter's only
   evaluates on a handle besides the caret script are `el => el.isConnected`
   (sl-g42r) and select!'s disabled-option question (sl-vjit, answered
   false in `stub`). true: the node is still in the page."
  true)

(defn- answer
  "A harmless return value of the method's declared type; another recording
   stub when that type is itself a Playwright interface (Page.mouse,
   Locator.elementHandle, ElementHandle.contentFrame)."
  [^Method m log]
  (let [rt (.getReturnType m)]
    (cond
      (= rt Void/TYPE) nil
      (= rt Boolean/TYPE) true
      (= rt Integer/TYPE) (int *count*)
      (= rt String) "x"
      (= "evaluate" (.getName m)) *connected*
      (and (.isInterface rt)
           (.startsWith (.getName rt) "com.microsoft.playwright.")) (stub rt log)
      :else nil)))

(defn- stub
  "A Proxy of the real interface `iface` that records every call (default
   methods included — a Proxy routes those to the handler too) as
   {:on <simple name> :method <name> :args [...]} in `log`."
  [^Class iface log]
  (Proxy/newProxyInstance
   (.getClassLoader iface) (into-array Class [iface])
   (reify InvocationHandler
     (invoke [_ proxy m args]
       (case (.getName m)
         "hashCode" (int (System/identityHashCode proxy))
         "equals" (identical? proxy (first args))
         "toString" (str "stub:" (.getSimpleName iface))
         ;; sl-zpau: the adapter asks every page whether it is closed before
         ;; it acts; a stub page is open, and the question is state, not a
         ;; receiver op — unrecorded, so the tables below stay about the ops.
         "isClosed" false
         (do (swap! log conj {:on (.getSimpleName iface) :method (.getName m) :args (vec args)})
             ;; sl-vjit: select!'s own question — is the option it names
             ;; disabled? A stub option is not.
             (if (and (= "evaluate" (.getName m))
                      (some-> args first str (.contains "s.options")))
               false
               (answer m log))))))))

(def ^:private receiver-class
  {:handle com.microsoft.playwright.ElementHandle
   :locator com.microsoft.playwright.Locator})

(defn- browser-on [log]
  (pw-browser/make-playwright-browser
   (stub com.microsoft.playwright.Page log)
   {:playwright nil :browser nil :context nil
    :last-dialog (atom nil) :active-frame (atom nil)}))

;; -----------------------------------------------------------------------------
;; The table
;; -----------------------------------------------------------------------------

(def ^:private budget-ms 3000)

(def ^:private rows
  "op → {:call (fn [browser target]) ; the protocol call
         :kind :action | :read          ; sl-g42r: an action asks a handle
                                        ; whether its node is still in the
                                        ; page BEFORE acting, a read AFTER
         :method {:handle … :locator …} ; the Playwright method that must be
                                        ; reached on that receiver (nil: none)
         :timed #{…}}                   ; receivers on which the step budget
                                        ; must ride an options object"
  {:click!        {:kind :action :call #(bp/click! %1 %2)
                   :method {:handle "click" :locator "click"} :timed #{:handle :locator}}
   :doubleclick!  {:kind :action :call #(bp/doubleclick! %1 %2)
                   :method {:handle "dblclick" :locator "dblclick"} :timed #{:handle :locator}}
   :rightclick!   {:kind :action :call #(bp/rightclick! %1 %2)
                   :method {:handle "click" :locator "click"} :timed #{:handle :locator}}
   :move-to!      {:kind :action :call #(bp/move-to! %1 %2)
                   :method {:handle "hover" :locator "hover"} :timed #{:handle :locator}}
   ;; ElementHandle has no dragTo: the hand-made sequence hovers each end.
   :drag-to!      {:kind :action :call #(bp/drag-to! %1 %2 %2)
                   :method {:handle "hover" :locator "dragTo"} :timed #{:handle :locator}}
   :fill!         {:kind :action :call #(bp/fill! %1 %2 "f")
                   :method {:handle "fill" :locator "fill"} :timed #{:handle :locator}}
   ;; ElementHandle has no pressSequentially; `type` is its older name.
   :type!         {:kind :action :call #(bp/type! %1 %2 "t")
                   :method {:handle "type" :locator "pressSequentially"} :timed #{:handle :locator}}
   ;; A handle is one node, counted without a query (it is only asked
   ;; whether it is still in the page).
   :element-count {:kind :read :call #(bp/element-count %1 %2)
                   :method {:handle nil :locator "count"} :timed #{}}
   ;; ElementHandle reads take no options (and do not wait).
   ;; sl-8d30: one evaluate — "" for an element not shown, else innerText.
   :get-text      {:kind :read :call #(bp/get-text %1 %2)
                   :method {:handle "evaluate" :locator "evaluate"} :timed #{:locator}}
   :visible?      {:kind :read :call #(bp/visible? %1 %2)
                   :method {:handle "isVisible" :locator "isVisible"} :timed #{}}
   :scroll-to!    {:kind :action :call #(bp/scroll-to! %1 %2)
                   :method {:handle "scrollIntoViewIfNeeded" :locator "scrollIntoViewIfNeeded"}
                   :timed #{:handle :locator}}
   ;; ElementHandle has no clear; fill "" is what Locator.clear is.
   :clear!        {:kind :action :call #(bp/clear! %1 %2)
                   :method {:handle "fill" :locator "clear"} :timed #{:handle :locator}}
   :select!       {:kind :action :call #(bp/select! %1 %2 "b")
                   :method {:handle "selectOption" :locator "selectOption"} :timed #{:handle :locator}}
   :get-attribute {:kind :read :call #(bp/get-attribute %1 %2 "href")
                   :method {:handle "getAttribute" :locator "getAttribute"} :timed #{:locator}}
   ;; Bare on a handle: 1.65.0 rejects ElementHandle.inputValue(options)
   ;; with an internal error (sl-h1gl); the live matrix is what sees that.
   :get-value     {:kind :read :call #(bp/get-value %1 %2)
                   :method {:handle "inputValue" :locator "inputValue"} :timed #{:locator}}
   :enabled?      {:kind :read :call #(bp/enabled? %1 %2)
                   :method {:handle "isEnabled" :locator "isEnabled"} :timed #{:locator}}
   :switch-to-frame! {:kind :action :call #(bp/switch-to-frame! %1 %2)
                      ;; sl-17ca: the Locator's elementHandle waits, so it takes the budget.
                      :method {:handle "contentFrame" :locator "elementHandle"} :timed #{:locator}}
   :query-all     {:kind :read :call #(bp/query-all %1 %2 {:q {:css ".x"}})
                   :method {:handle "querySelectorAll" :locator "locator"} :timed #{}}})

(def ^:private no-element-ops
  "Protocol operations that take no element."
  #{:open-to! :get-url :get-title :go-back! :go-forward! :refresh!
    :scroll-to-position! :press-key! :accept-alert! :dismiss-alert!
    :get-alert-text :maximize-window! :set-window-size!
    :switch-to-next-window! :switch-to-main-frame!
    ;; sl-zpau: windows as values — a handle, not an element
    :list-windows :switch-to-window!
    ;; sl-9cjbd: a window by its address — a rule, not an element
    :switch-to-window-at!})

(def ^:private covered-elsewhere
  "Element-taking operations whose handle/Locator split has its own tests:
   pruning in webdriver.playwright.browser-test (both `:members` modes, both scope
   shapes), the identity read in browser.identity-test."
  #{:query-all-pruned :computed-identity})

(deftest every-protocol-operation-is-accounted-for
  (let [declared (set (keys (:sigs bp/IBrowser)))
        known (set/union (set (keys rows)) no-element-ops covered-elsewhere)]
    (is (= #{} (set/difference declared known))
        "a new IBrowser operation: give it a row in `rows` if it takes an element, else add it to `no-element-ops`")
    (is (= #{} (set/difference known declared))
        "an operation named here is no longer on the protocol")))

;; -----------------------------------------------------------------------------
;; The matrix
;; -----------------------------------------------------------------------------

(defn- options-args
  "Every recorded argument that is a Playwright options object."
  [calls]
  (for [{:keys [args]} calls
        a args
        :when (and a (.endsWith (.getName (class a)) "Options"))]
    a))

(defn- field [o fname]
  (.get (.getField (class o) fname) o))

(defn- run-row [op kind bound?]
  (let [log (atom [])
        browser (browser-on log)
        target {:el (stub (receiver-class kind) log)}
        {:keys [call]} (rows op)]
    (reset! log [])
    (if bound?
      (binding [bp/*op-timeout-ms* budget-ms] (call browser target))
      (call browser target))
    @log))

(deftest every-element-operation-answers-on-a-handle-and-on-a-locator
  (doseq [[op {:keys [method timed]}] (sort-by key rows)
          kind [:handle :locator]
          bound? [false true]]
    (testing (str op " on a " (name kind) (if bound? ", budget bound" ", no budget"))
      (let [calls (try (run-row op kind bound?)
                       (catch Throwable t
                         (is false (str "threw: " (or (ex-message t) t)))
                         nil))
            opts (options-args calls)]
        (when calls
          (when-some [m (method kind)]
            (is (some #(= m (:method %)) calls)
                (str "expected ." m ", saw " (mapv :method calls))))
          (testing "an options object is the receiver's own flavour"
            (doseq [o opts]
              (is (= (receiver-class kind) (.getEnclosingClass (class o))))))
          (when bound?
            (if (timed kind)
              (is (some #(= (double budget-ms) (field % "timeout")) opts)
                  "the step budget did not ride an options object")
              (is (empty? (filter #(= (double budget-ms) (field % "timeout")) opts))))))))))

(deftest right-click-is-a-right-click-on-both-receivers
  (doseq [kind [:handle :locator] bound? [false true]]
    (let [opts (options-args (run-row :rightclick! kind bound?))]
      (is (= ["RIGHT"] (mapv #(str (field % "button")) opts)) (str kind " " bound?)))))

(deftest a-drag-with-a-handle-at-either-end-hovers-the-target-twice
  ;; Playwright's own guidance for a hand-made drag: the second move over
  ;; the target is what fires dragover in every engine.
  (let [log (atom [])
        browser (browser-on log)
        from {:el (stub (receiver-class :handle) log)}
        to {:el (stub (receiver-class :locator) log)}]
    (reset! log [])
    (bp/drag-to! browser from to)
    ;; sl-innr: the Locator end is counted first (non-waiting; two
    ;; matches refuse for that end), then the handle end is asked whether
    ;; it is still in the page before the mouse moves at all (sl-g42r).
    ;; First of all, an action's dialog pump (sl-hlvv, `call-postures`):
    ;; a context cookie read, never the page.
    (is (= [["Page" "context"] ["BrowserContext" "cookies"]
            ["Locator" "count"]
            ["ElementHandle" "evaluate"]
            ["Page" "mouse"] ["ElementHandle" "hover"] ["Mouse" "down"]
            ["Locator" "hover"] ["Locator" "hover"] ["Mouse" "up"]]
           (mapv (juxt :on :method) @log)))))

(deftest a-handle-counts-as-one-and-is-only-asked-whether-it-is-still-there
  (let [calls (run-row :element-count :handle true)]
    (is (= [["ElementHandle" "evaluate" ["el => el.isConnected"]]]
           (mapv (juxt :on :method :args) calls))
        "no query: one node, counted as 1 once it says it is still in the page (sl-g42r)")))

(deftest a-hand-made-drag-releases-the-button-when-the-target-hover-throws
  ;; sl-pbrc fit pass: without the release, the next step starts mid-drag.
  (let [log (atom [])
        browser (browser-on log)
        from {:el (stub (receiver-class :handle) log)}
        boom (Proxy/newProxyInstance
              (.getClassLoader com.microsoft.playwright.ElementHandle)
              (into-array Class [com.microsoft.playwright.ElementHandle])
              (reify InvocationHandler
                (invoke [_ _ m _]
                  (case (.getName m)
                    "hover" (throw (ex-info "the hover failed" {}))
                    ;; still in the page when asked (sl-g42r): the failure
                    ;; under test is the hover's, mid-drag
                    "evaluate" true
                    nil))))]
    (reset! log [])
    (is (thrown? Throwable (bp/drag-to! browser from {:el boom})))
    (is (= [["Mouse" "down"] ["Mouse" "up"]]
           (->> @log (filter #(= "Mouse" (:on %))) (mapv (juxt :on :method)))))))

;; -----------------------------------------------------------------------------
;; A snapshot member whose node has left the page (sl-g42r)
;; -----------------------------------------------------------------------------

(defn- on-handle
  "Run `op` on a handle stub that answers `connected` to the
   is-it-still-there probe. → {:calls [methods called ON the element]
   :all [every method called] :thrown ex-or-nil}"
  [op connected]
  (let [log (atom [])
        browser (browser-on log)
        target {:el (stub (receiver-class :handle) log)}
        thrown (binding [*connected* connected]
                 (try ((:call (rows op)) browser target) nil
                      (catch Throwable t t)))]
    {:calls (mapv :method (filter #(= "ElementHandle" (:on %)) @log))
     :all (mapv :method @log)
     :thrown thrown}))

(deftest an-action-asks-first-and-a-read-asks-after
  (doseq [[op {:keys [kind method]}] (sort-by key rows)
          :let [{:keys [calls thrown]} (on-handle op true)
                m (method :handle)]]
    (testing (str op " (" (name kind) ") on a live handle")
      (is (nil? thrown))
      (is (some #{"evaluate"} calls) "the node is asked whether it is still in the page")
      (when m
        (case kind
          :action (is (< (.indexOf ^java.util.List calls "evaluate") (.indexOf ^java.util.List calls m))
                      (str "asked BEFORE ." m ": " calls))
          :read (is (< (.indexOf ^java.util.List calls m) (.lastIndexOf ^java.util.List calls "evaluate"))
                    (str "asked AFTER ." m ": " calls)))))))

(deftest a-stale-handle-is-the-named-error-and-an-action-is-never-sent
  (doseq [[op {:keys [kind method]}] (sort-by key rows)
          :let [{:keys [calls all thrown]} (on-handle op false)
                m (method :handle)]]
    (testing (str op " (" (name kind) ") on a handle whose node has left the page")
      (is (= :browser/stale-member (:type (ex-data thrown))) (str "threw " thrown))
      (is (true? (:boundary (ex-data thrown))) "in boundary form: the step layer can name the reference")
      (is (= op (:op (ex-data thrown))))
      (when (= :action kind)
        (is (not-any? #{m} calls) (str "." m " was sent to a node that is gone: " calls))
        (is (not-any? #{"down" "up"} all) "no mouse button went down")))))

(deftest a-locator-is-never-asked
  ;; A Locator is re-found at every use; staleness is not a question for it.
  (doseq [[op {:keys [call]}] (sort-by key rows)]
    (let [log (atom [])
          browser (browser-on log)]
      (binding [*connected* false]
        (call browser {:el (stub (receiver-class :locator) log)}))
      (is (not-any? #(and (= "Locator" (:on %)) (= "evaluate" (:method %))
                          (= "el => el.isConnected" (first (:args %))))
                    @log)
          (str op)))))

;; -----------------------------------------------------------------------------
;; The :current hop against the real interfaces (sl-x7rw)
;; -----------------------------------------------------------------------------

(defn- current-browser-on [log]
  (pw-browser/make-playwright-browser
   (stub com.microsoft.playwright.Page log)
   {:playwright nil :browser nil :context nil
    :last-dialog (atom nil) :active-frame (atom nil)
    :members :current :prune-engine? true}))

(def ^:private two-members (java.util.HashMap. {"count" (int 2)}))

(deftest the-current-hop-resolves-against-the-real-playwright-overloads
  ;; The same guard as the table above, for the calls the :current hop makes:
  ;; Page.evaluate(String, Object), Locator.evaluate(String, Object[,
  ;; EvaluateOptions]), locator(String), nth(int), Selectors.register(String,
  ;; String). A re-pin that moves one turns this red with no browser.
  (doseq [scope-kind [:document :locator] bound? [false true]]
    (testing (str "scope " scope-kind (if bound? ", budget bound" ", no budget"))
      (let [log (atom [])
            browser (current-browser-on log)
            scope (if (= :document scope-kind) :document {:el (stub com.microsoft.playwright.Locator log)})
            hop #(bp/query-all-pruned browser scope {:q {:css ".post"}} [{:q {:css ".post"}}])
            members (binding [*connected* two-members]
                      (if bound? (binding [bp/*op-timeout-ms* budget-ms] (hop)) (hop)))
            calls @log
            on (if (= :document scope-kind) "Page" "Locator")]
        (is (= 2 (count members)))
        (is (every? #(instance? com.microsoft.playwright.Locator (:el %)) members)
            "a :current member is a Locator")
        (is (not-any? #(instance? com.microsoft.playwright.ElementHandle (:el %)) members)
            "never a handle")
        (is (= [[on "evaluate"] [on "locator"] ["Locator" "nth"] ["Locator" "nth"]]
               (mapv (juxt :on :method) calls))
            "one evaluate, one collection Locator, one nth per member, nothing else")
        (is (= [0 1] (->> calls (filter #(= "nth" (:method %))) (mapv (comp first :args)))))
        (when (and bound? (= :locator scope-kind))
          (is (= [(double budget-ms)] (mapv #(field % "timeout") (options-args calls)))
              "the count call carries the step budget"))))))

(deftest every-element-operation-answers-on-a-current-member
  ;; A :current member takes the adapter's Locator branch in all of them: none
  ;; asks whether the node is still there, none of the handle special cases.
  (doseq [[op {:keys [call method]}] (sort-by key rows)]
    (testing (str op)
      (let [log (atom [])
            browser (current-browser-on log)
            member (binding [*connected* two-members]
                     (second (bp/query-all-pruned browser :document {:q {:css ".post"}} [{:q {:css ".post"}}])))]
        (reset! log [])
        (binding [bp/*op-timeout-ms* budget-ms] (call browser member))
        (when-some [m (method :locator)]
          (is (some #(and (= "Locator" (:on %)) (= m (:method %))) @log)
              (str "expected Locator." m ", saw " (mapv (juxt :on :method) @log))))
        (is (not-any? #(= "el => el.isConnected" (first (:args %))) @log))))))

(deftest registering-the-engine-resolves-against-the-real-selectors-interface
  (let [log (atom [])
        pw (stub com.microsoft.playwright.Playwright log)]
    (is (true? (pw-browser/register-prune-engine! pw :current)))
    (is (= [["Playwright" "selectors"] ["Selectors" "register"]] (mapv (juxt :on :method) @log)))
    (is (= "sl-prune" (first (:args (second @log)))))
    (is (every? string? (:args (second @log))) "the (String name, String script) overload")))


(deftest an-identity-read-of-two-matches-is-refused-as-ambiguity
  ;; sl-t0h4: as WebDriver's lookup does — before any read, nothing snapshotted
  (let [log (atom [])
        browser (browser-on log)
        r (binding [*count* 2]
            (try (bp/computed-identity browser {:q {:css "button.twin"}} {:role "button" :name "Twin"})
                 (catch clojure.lang.ExceptionInfo e e)))]
    (is (= :browser/ambiguous-target (:type (ex-data r))) (pr-str r))
    (is (= 2 (:count (ex-data r))))
    (is (not-any? #(= "ariaSnapshot" (:method %)) @log) "no snapshot of the first")
    (is (not-any? #(= "and" (:method %)) @log) "no role read either")))
