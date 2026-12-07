(ns shiftlefter.browser.identity-test
  "The browser side of the identity check without a browser (sl-37b2):
   the resolve-path helper's command cost (pin a), the two readers' retry
   and outcome rules against stub thunks (pin f), and the ariaSnapshot
   line parser."
  (:require [clojure.test :refer [deftest is testing]]
            [shiftlefter.browser.identity :as bi]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.intent.identity :as id]
            [shiftlefter.step :as step]))

;; -----------------------------------------------------------------------------
;; Fixtures
;; -----------------------------------------------------------------------------

(def ^:private intents
  "Checkout.submit declares both keys; Checkout.email declares none;
   Feed.post[n].author declares a role, two hops down."
  {:lookup {["Checkout" "submit"] {:bindings {:web {:css "#submit"}}
                                   :identity {:role "button" :name "Place order"}}
            ["Checkout" "email"] {:bindings {:web {:css "#email"}}}
            ["Post" "author"] {:bindings {:web {:css ".author"}}
                               :identity {:role "link"}}}
   :regions {"Checkout" {:root :unrooted :collections {} :elements #{"submit" "email"}}
             "Feed" {:root :unrooted
                     :collections {:post {:intent "Post" :selector {:web {:css ".post"}} :cardinality :many}}
                     :elements #{}}
             "Post" {:root :unrooted :collections {} :elements #{"author"}}}})

(defn- counting-browser
  "Records every protocol call; `answer` is the computed-identity outcome."
  [calls answer]
  #_{:clj-kondo/ignore [:missing-protocol-method]}
  (reify bp/IBrowser
    (computed-identity [_ target declared]
      (swap! calls conj [:computed-identity target declared])
      answer)))

(defn- run-check
  "check! under a bound accumulator; returns [return-value recorded-outcomes calls]."
  [ref level answer]
  (let [calls (atom []) outcomes (atom [])]
    (binding [step/*identity-outcomes* outcomes]
      (let [r (bi/check! (counting-browser calls answer) intents ref :web {:q {:css "x"}} level)]
        [r @outcomes @calls]))))

;; -----------------------------------------------------------------------------
;; The helper (pin a: undeclared == zero commands)
;; -----------------------------------------------------------------------------

(deftest declared-identity-walks-to-the-terminal-element
  (is (= {:role "button" :name "Place order"} (bi/declared-identity intents "Checkout.submit")))
  (is (= {:role "link"} (bi/declared-identity intents "Feed.post[2].author")))
  (is (nil? (bi/declared-identity intents "Checkout.email")) "undeclared")
  (is (nil? (bi/declared-identity intents "{:css \"#x\"}")) "an EDN locator declares nothing")
  (is (nil? (bi/declared-identity intents "Nope.thing")))
  (is (nil? (bi/declared-identity nil "Checkout.submit"))))

(deftest undeclared-element-costs-nothing-and-records-nothing
  (let [[r outcomes calls] (run-check "Checkout.email" :warn {:outcome :read :role "x" :name "y"})]
    (is (= {:q {:css "x"}} r) "the target is returned untouched")
    (is (= [] calls) "zero driver commands")
    (is (= [] outcomes))))

(deftest off-skips-the-read-even-when-declared
  (let [[_ outcomes calls] (run-check "Checkout.submit" :off {:outcome :read :role "x" :name "y"})]
    (is (= [] calls))
    (is (= [] outcomes))))

(deftest declared-element-costs-exactly-one-read
  (testing "confirmed: one call, a confirmed record, nothing to lift"
    (let [[r outcomes calls] (run-check "Checkout.submit" :warn {:outcome :read :role "button" :name "Place order"})]
      (is (= {:q {:css "x"}} r))
      (is (= [[:computed-identity {:q {:css "x"}} {:role "button" :name "Place order"}]] calls)
          "the declared pair rides along as the backend's hint")
      (is (= [{:type :identity/confirmed :ref "Checkout.submit" :interface :web}] outcomes))))
  (testing "drift: one call, one drift record"
    (let [[_ outcomes _] (run-check "Checkout.submit" :warn {:outcome :read :role "button" :name "Pay now"})]
      (is (= [:identity/drift] (mapv :type outcomes)))))
  (testing "absent pre-read: one unverified record with the not-found reason"
    (let [[_ outcomes _] (run-check "Checkout.submit" :warn {:outcome :absent})]
      (is (= [[:identity/unverified :not-found-at-read]] (mapv (juxt :type :reason) outcomes)))))
  (testing "the read never throws into the step, whatever the backend answers"
    (let [[r outcomes _] (run-check "Checkout.submit" :warn {:outcome :unverified :reason "element stale at read time"})]
      (is (= {:q {:css "x"}} r))
      (is (= [:identity/unverified] (mapv :type outcomes))))))

(deftest error-level-throws-for-drift-missing-and-unverified-never-absent
  ;; sl-mons (Chair 11-21 11:20): at :error an unverified read throws like a
  ;; drift — class :observation, not :assertion; an absent pre-read never does
  (let [thrown (fn [answer]
                 (try (run-check "Checkout.submit" :error answer) nil
                      (catch clojure.lang.ExceptionInfo e (ex-data e))))]
    (is (= [:identity/drift :assertion]
           ((juxt :type :error/class) (thrown {:outcome :read :role "button" :name "Pay now"}))))
    (is (= [:identity/missing :assertion]
           ((juxt :type :error/class) (thrown {:outcome :read :role nil :name "Place order"}))))
    (is (= [:identity/unverified :observation]
           ((juxt :type :error/class) (thrown {:outcome :unverified :reason "element stale at read time"}))))
    (is (nil? (thrown {:outcome :absent})) "the op's own error stays the truth")
    (is (nil? (thrown {:outcome :read :role "button" :name "Place order"})))
    (testing "the throw is the retry signal the step path polls on"
      (is (id/failure-signal? (bi/failure (id/unverified "Checkout.submit" :web {:role "button"} "stale")))))))

(deftest unbound-accumulator-still-reads-and-returns
  (let [calls (atom [])
        r (bi/check! (counting-browser calls {:outcome :absent}) intents "Checkout.submit" :web {:el :h} :warn)]
    (is (= {:el :h} r))
    (is (= 1 (count @calls)))))

;; -----------------------------------------------------------------------------
;; WebDriver reader (pin f: one re-find-and-retry; never a throw)
;; -----------------------------------------------------------------------------

(defn- stale []
  (ex-info "stale" {:response {:value {:error "stale element reference"}}}))

(defn- gone []
  (ex-info "gone" {:response {:value {:error "no such element"}}}))

(defn- scripted-get
  "A `get` whose answers come from a queue: a Throwable entry throws."
  [answers]
  (let [q (atom answers)]
    (fn [_el _leaf]
      (let [a (first @q)]
        (swap! q rest)
        (if (instance? Throwable a) (throw a) a)))))

(deftest etaoin-read-happy-path-is-two-gets
  (let [finds (atom 0)]
    (is (= {:outcome :read :role "button" :name "Place order"}
           (bi/etaoin-read (fn [] (swap! finds inc) "el-1")
                           (scripted-get ["button" "Place order"]))))
    (is (= 1 @finds))))

(deftest etaoin-read-absent-is-absent-not-a-throw
  (is (= {:outcome :absent} (bi/etaoin-read (fn [] (throw (gone))) (scripted-get [])))))

(deftest etaoin-read-stale-once-then-ok-is-confirmed-after-one-retry
  (let [finds (atom 0)]
    (is (= {:outcome :read :role "button" :name "Place order"}
           (bi/etaoin-read (fn [] (swap! finds inc) "el")
                           (scripted-get [(stale) "button" "Place order"]))))
    (is (= 2 @finds) "the retry re-finds")))

(deftest etaoin-read-stale-twice-is-unverified-never-drift
  (is (= {:outcome :unverified :reason "element stale at read time"}
         (bi/etaoin-read (fn [] "el") (scripted-get [(stale) (stale)])))))

(deftest etaoin-read-driver-error-twice-names-the-error
  (is (= {:outcome :unverified :reason "driver error at read time: boom"}
         (bi/etaoin-read (fn [] "el") (scripted-get [(RuntimeException. "boom") (RuntimeException. "boom")])))))

(deftest etaoin-read-element-gone-on-retry-is-absent
  (is (= {:outcome :absent}
         (bi/etaoin-read (fn [] "el") (scripted-get [(stale) (gone)])))))

;; -----------------------------------------------------------------------------
;; Playwright reader (count forms first; snapshot on the drift path only)
;; -----------------------------------------------------------------------------

(defn- pw-ops
  [& {:keys [role-count count snapshot snapshot?] :or {snapshot? true}}]
  (let [log (atom [])
        wrap (fn [k v] (when v (fn [] (swap! log conj k)
                                 (if (instance? Throwable v) (throw v) v))))]
    {:log log
     :ops {:role-count (wrap :role-count role-count)
           :count (wrap :count count)
           :snapshot (wrap :snapshot snapshot)
           :snapshot? snapshot?}}))

(def ^:private declared {:role "button" :name "Place order"})

(deftest playwright-read-happy-path-is-one-non-waiting-count
  (let [{:keys [log ops]} (pw-ops :role-count 1 :count 1 :snapshot "- button \"Place order\"")]
    (is (= {:outcome :read :role "button" :name "Place order"} (bi/playwright-read ops declared)))
    (is (= [:role-count] @log) "nothing else ran")))

(deftest playwright-read-absent-is-two-counts-no-snapshot
  (let [{:keys [log ops]} (pw-ops :role-count 0 :count 0 :snapshot "never")]
    (is (= {:outcome :absent} (bi/playwright-read ops declared)))
    (is (= [:role-count :count] @log))))

(deftest playwright-read-drift-path-reads-the-snapshot
  (let [{:keys [log ops]} (pw-ops :role-count 0 :count 1 :snapshot "- button \"Submit order\"")]
    (is (= {:outcome :read :role "button" :name "Submit order"} (bi/playwright-read ops declared)))
    (is (= [:role-count :count :snapshot] @log))))

(deftest playwright-read-empty-snapshot-is-the-absence-pair
  ;; present but not in the accessibility tree (a closed <dialog>): a READ of
  ;; no role / no name — a finding under any declaration, never unverified.
  (let [{:keys [ops]} (pw-ops :role-count 0 :count 1 :snapshot "")]
    (is (= {:outcome :read :role nil :name nil} (bi/playwright-read ops declared)))))

(deftest playwright-read-a-quoted-snapshot-key-is-read-not-unverified
  ;; sl-xjoo: the Warden's live case — :name only (no :role, so no count
  ;; form), a button labelled "Order #12": the snapshot key is quoted
  (let [{:keys [ops]} (pw-ops :count 1 :snapshot "- 'button \"Order #12\"'")]
    (is (= {:outcome :read :role "button" :name "Order #12"}
           (bi/playwright-read ops {:name "Order #12"})))))

(deftest playwright-read-a-name-the-snapshot-leaves-out-is-unverified-not-a-drift
  ;; sl-xjoo J2: the serializer writes the name only when it is at most 900
  ;; characters; a longer one leaves the key nameless, which read as a
  ;; false drift to "".
  (let [long-name (apply str (repeat 901 "a"))
        {:keys [ops]} (pw-ops :role-count 0 :count 1 :snapshot "- button")]
    (is (= {:outcome :unverified
            :reason "accessible name longer than 900 characters: the snapshot leaves it out"}
           (bi/playwright-read ops {:role "button" :name long-name}))))
  (testing "at 900 characters the name is written, and a nameless key is a real read"
    (let [{:keys [ops]} (pw-ops :role-count 0 :count 1 :snapshot "- button")]
      (is (= {:outcome :read :role "button" :name ""}
             (bi/playwright-read ops {:role "button" :name (apply str (repeat 900 "a"))}))))))

(deftest playwright-read-garbage-snapshot-is-unverified
  (let [{:keys [ops]} (pw-ops :role-count 0 :count 1 :snapshot "not a snapshot")]
    (is (= {:outcome :unverified :reason "accessibility snapshot unreadable"} (bi/playwright-read ops declared)))))

(deftest playwright-read-name-only-declaration-skips-the-role-form
  (let [{:keys [log ops]} (pw-ops :role-count nil :count 1 :snapshot "- button \"Place order\"")]
    (is (= {:outcome :read :role "button" :name "Place order"} (bi/playwright-read ops {:name "Place order"})))
    (is (= [:count :snapshot] @log))))

(deftest playwright-read-snapshot-timeout-is-unverified
  (let [timeout (proxy [RuntimeException] ["Timeout 500ms exceeded"])
        ;; the real class is com.microsoft.playwright.TimeoutError; the reader
        ;; keys on the class NAME so this ns needs no Playwright on the classpath
        te (doto (Class/forName "com.microsoft.playwright.TimeoutError"))
        inst (.newInstance (.getConstructor te (into-array Class [String])) (object-array ["Timeout 500ms exceeded"]))
        {:keys [ops]} (pw-ops :role-count 0 :count 1 :snapshot inst)]
    (is (some? timeout))
    (is (= {:outcome :unverified :reason "accessibility snapshot timed out"} (bi/playwright-read ops declared)))))

(deftest playwright-read-pruned-handle-is-unverified-with-the-reason
  (let [{:keys [ops]} (pw-ops :role-count nil :count 1 :snapshot "x" :snapshot? false)]
    (is (= :unverified (:outcome (bi/playwright-read ops declared))))
    (is (re-find #"ElementHandle" (:reason (bi/playwright-read ops declared))))))

(deftest playwright-read-other-driver-error-is-unverified
  (let [{:keys [ops]} (pw-ops :role-count (RuntimeException. "target closed") :count 1 :snapshot "x")]
    (is (= {:outcome :unverified :reason "driver error at read time: target closed"}
           (bi/playwright-read ops declared)))))

;; -----------------------------------------------------------------------------
;; ariaSnapshot first-line parser
;; -----------------------------------------------------------------------------

(deftest parse-aria-snapshot-shapes
  (is (= {:role "button" :name "Place order"} (bi/parse-aria-snapshot "- button \"Place order\"")))
  (is (= {:role "heading" :name "Title"} (bi/parse-aria-snapshot "- heading \"Title\" [level=1]")))
  (is (= {:role "button" :name ""} (bi/parse-aria-snapshot "- button")))
  (is (= {:role "button" :name ""} (bi/parse-aria-snapshot "- button [disabled]")))
  (is (= {:role "link" :name "Say \"hi\""} (bi/parse-aria-snapshot "- link \"Say \\\"hi\\\"\"")))
  (is (= {:role "list" :name ""} (bi/parse-aria-snapshot "- list:\n  - listitem \"a\"")))
  (testing "the container and value shapes seen live on the elements page"
    (is (= {:role "combobox" :name "Country"} (bi/parse-aria-snapshot "- combobox \"Country\":")))
    (is (= {:role "table" :name "Orders"} (bi/parse-aria-snapshot "- table \"Orders\":\n  - row \"Id\":")))
    (is (= {:role "row" :name "1 $10"} (bi/parse-aria-snapshot "- row \"1 $10\":")))
    (is (= {:role "slider" :name "Volume"} (bi/parse-aria-snapshot "- slider \"Volume\": \"50\"")))
    (is (= {:role "listitem" :name ""} (bi/parse-aria-snapshot "- listitem: First")))
    (is (= {:role "group" :name ""} (bi/parse-aria-snapshot "- group: More")))
    (is (= {:role "img" :name "Company logo"} (bi/parse-aria-snapshot "- img \"Company logo\""))))
  (testing "a role-less text node: no role, no name (the absence pair)"
    (is (= {:role nil :name nil :text "plain text, no role, no name"}
           (bi/parse-aria-snapshot "- text: plain text, no role, no name"))))
  (is (nil? (bi/parse-aria-snapshot "")))
  (is (nil? (bi/parse-aria-snapshot nil)))
  (is (nil? (bi/parse-aria-snapshot "not a snapshot"))))

(deftest parse-aria-snapshot-reads-what-the-serializer-writes
  ;; sl-xjoo (Warden A08): Playwright wraps a snapshot key in YAML single
  ;; quotes when the name holds ' #', ': ', a brace or a backtick, and writes
  ;; the name with JSON.stringify — the old regex read neither, so
  ;; {:name "Order #12"} was 'unverified' and a backslash was a false drift.
  ;; Every line below is EXACTLY what the pinned 1.65.0 driver writes: made
  ;; by its own two functions (coreBundle.js yamlEscapeKeyIfNeeded and
  ;; yamlStringNeedsQuotes, copied verbatim into node) over
  ;; `role + " " + JSON.stringify(name) + attrs`.
  (doseq [[line role nm]
          [["- 'button \"Order #12\"'" "button" "Order #12"]
           ["- 'button \"Total: $5\"'" "button" "Total: $5"]
           ["- 'button \"a {b}\"'" "button" "a {b}"]
           ["- 'button \"tick `x`\"'" "button" "tick `x`"]
           ["- button \"C:\\\\Users\"" "button" "C:\\Users"]
           ["- 'button \"it''s: here\"'" "button" "it's: here"]
           ["- 'heading \"Step 1: pay\" [level=2]'" "heading" "Step 1: pay"]
           ["- button \"say \\\"hi\\\"\"" "button" "say \"hi\""]
           ;; a quoted container: the colon follows the closing quote
           ["- 'group \"Order #12\"':\n  - button \"x\"" "group" "Order #12"]
           ;; JSON's other escapes
           ["- button \"tab\\there\\u00e9\"" "button" "tab\there\u00e9"]]]
    (is (= {:role role :name nm} (bi/parse-aria-snapshot line)) line)))
