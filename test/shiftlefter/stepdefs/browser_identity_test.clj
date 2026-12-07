(ns shiftlefter.stepdefs.browser-identity-test
  "The identity check on the real step bodies, with a stub browser (sl-37b2):
   which steps read (presence-expecting ones), which do not (absence and
   count frames), that a step's own outcome is never changed by the read,
   and that a missing element keeps the op's own error (pin f, Tower rule 3)."
  (:require [babashka.fs :as fs]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.capabilities.ctx :as cap]
            [shiftlefter.intent.identity :as id]
            [shiftlefter.intent.state :as intent-state]
            [shiftlefter.step :as step]
            [shiftlefter.stepengine.bind :as bind]
            [shiftlefter.stepengine.bindings :as bindings]
            [shiftlefter.stepengine.registry :as registry]
            [shiftlefter.stepdefs.browser]))

;; -----------------------------------------------------------------------------
;; Fixtures
;; -----------------------------------------------------------------------------

(def ^:private checkout-edn
  "Checkout.submit declares both keys; Checkout.email declares none."
  (pr-str {:intent "Checkout"
           :elements {:submit {:bindings {:web {:css "#submit"}}
                               :role "button" :name "Place order"}
                      :email {:bindings {:web {:css "#email"}}}}}))

(use-fixtures :each
  (fn [f]
    (let [dir (fs/create-temp-dir {:prefix "identity-steps-"})]
      ;; The registry is process-global and other namespaces clear it; load
      ;; the builtin browser steps fresh for every test, as the sibling
      ;; stepdef namespaces do (sl-7kwh: a seed-dependent empty registry
      ;; made find-stepdef return nil here).
      (registry/clear-registry!)
      (require 'shiftlefter.stepdefs.browser :reload)
      (spit (str (fs/file dir "checkout.edn")) checkout-edn)
      (intent-state/reload-intents! (str dir))
      (try (f)
           (finally
             (intent-state/clear-intents!)
             (fs/delete-tree dir))))))

(defn- no-such-element []
  (ex-info "no such element: #submit" {:response {:value {:error "no such element"}}}))

(defn- stub
  "A browser whose element ops answer from `opts`: `:present?` false makes
   every element op throw no-such-element; `:identity` is the read's answer —
   a single outcome map, or a VECTOR of outcomes answered in order (the last
   one repeats), to script a transient drift that settles (sl-9qli)."
  [calls {:keys [present? identity] :or {present? true}}]
  (let [answers (atom (if (sequential? identity) (vec identity) [identity]))
        next-identity! (fn [] (let [[h & t] @answers] (when (seq t) (reset! answers (vec t))) h))
        present! (fn [] (when-not present? (throw (no-such-element))))]
    #_{:clj-kondo/ignore [:missing-protocol-method]}
    (reify bp/IBrowser
      (click! [this loc] (swap! calls conj [:click! loc]) (present!) this)
      (fill! [this loc text] (swap! calls conj [:fill! loc text]) (present!) this)
      (get-text [_ loc] (swap! calls conj [:get-text loc]) (present!) "Total: 42")
      (visible? [_ loc] (swap! calls conj [:visible? loc]) present?)
      (element-count [_ loc] (swap! calls conj [:element-count loc]) (if present? 1 0))
      (query-all [_ _scope loc] (swap! calls conj [:query-all loc]) (if present? [{:el :e}] []))
      (query-all-pruned [_ _scope loc _b] (swap! calls conj [:query-all loc]) (if present? [{:el :e}] []))
      (computed-identity [_ loc declared] (swap! calls conj [:computed-identity loc declared]) (next-identity!)))))

(defn- find-stepdef [text]
  (first (filter #(re-matches (:pattern %) text) (registry/all-stepdefs))))

(defn- invoke
  "Run step `text` against a stub built from `opts`. Returns
   {:calls [...] :outcomes [...] :thrown e-or-nil}."
  [text opts]
  (let [calls (atom []) outcomes (atom [])
        browser (stub calls opts)
        ctx (cond-> (cap/assoc-capability {} :web browser :ephemeral :alice)
              (:level opts) (cap/assoc-run-enforcement {:identity-drift (:level opts)}))
        stepdef (find-stepdef text)
        matcher (doto (re-matcher (:pattern stepdef) text) (.matches))
        raw (mapv #(.group matcher %) (range 1 (inc (.groupCount matcher))))
        kinds (bind/default-slot-kinds (:metadata stepdef) (count raw))
        captures (:ok (bindings/normalize-captures raw kinds ctx))
        args (if (= (:arity stepdef) (inc (count captures))) (into [ctx] captures) captures)
        thrown (binding [step/*identity-outcomes* outcomes
                         shiftlefter.stepdefs.browser/*retry-timeout-ms* (or (:timeout-ms opts) 150)]
                 (try (apply (:fn stepdef) args) nil
                      (catch Exception e e)))]
    {:calls @calls :outcomes @outcomes :thrown thrown}))

(defn- ops [calls] (mapv first calls))

(def ^:private confirmed {:outcome :read :role "button" :name "Place order"})
(def ^:private drifted {:outcome :read :role "button" :name "Pay now"})
(def ^:private no-role {:outcome :read :role nil :name "Place order"})
(def ^:private drift-line
  "identity drift for Checkout.submit: declared button \"Place order\", found button \"Pay now\"")

;; -----------------------------------------------------------------------------
;; Pin (a): undeclared == exactly today's commands
;; -----------------------------------------------------------------------------

(deftest undeclared-element-issues-exactly-the-op
  (doseq [[text op] [[":alice clicks Checkout.email" :click!]
                     [":alice fills Checkout.email with 'x'" :fill!]
                     [":alice should see Checkout.email" :visible?]
                     [":alice should see Checkout.email with text 'Total'" :get-text]]]
    (testing text
      (let [{:keys [calls outcomes thrown]} (invoke text {:identity confirmed})]
        (is (nil? thrown))
        (is (= [op] (ops calls)) "no identity command, nothing else new")
        (is (= [] outcomes))))))

(deftest edn-locator-issues-exactly-the-op
  (let [{:keys [calls outcomes]} (invoke ":alice clicks {:css \"#x\"}" {:identity confirmed})]
    (is (= [:click!] (ops calls)))
    (is (= [] outcomes))))

;; -----------------------------------------------------------------------------
;; Declared: one read BEFORE the op, on every presence-expecting frame
;; -----------------------------------------------------------------------------

(deftest declared-element-reads-once-before-the-op
  (doseq [[text op] [[":alice clicks Checkout.submit" :click!]
                     [":alice fills Checkout.submit with 'x'" :fill!]
                     [":alice should see Checkout.submit" :visible?]
                     [":alice should see Checkout.submit with text 'Total'" :get-text]
                     [":alice waits for Checkout.submit" :visible?]]]
    (testing text
      (let [{:keys [calls outcomes thrown]} (invoke text {:identity confirmed})]
        (is (nil? thrown))
        (is (= [:computed-identity op] (ops calls)) "the read, then the op, nothing else")
        (is (= [{:q {:css "#submit"}} {:role "button" :name "Place order"}] (rest (first calls)))
            "the read takes the resolved target and the declared pair")
        (is (= [:identity/confirmed] (mapv :type outcomes)))))))

(deftest drift-is-recorded-and-the-step-still-passes
  (let [{:keys [calls outcomes thrown]} (invoke ":alice clicks Checkout.submit" {:identity drifted})]
    (is (nil? thrown) "the binding found something; the step acts")
    (is (= [:computed-identity :click!] (ops calls)))
    (is (= [:identity/drift] (mapv :type outcomes)))
    (is (= [{:type :identity/drift :ref "Checkout.submit"}]
           (mapv #(select-keys % [:type :ref]) (id/lift-findings outcomes :passed))))))

(deftest off-level-skips-the-read
  (let [{:keys [calls outcomes]} (invoke ":alice clicks Checkout.submit" {:identity drifted :level :off})]
    (is (= [:click!] (ops calls)))
    (is (= [] outcomes))))

;; -----------------------------------------------------------------------------
;; The two non-reading frames (the rule, not an exception)
;; -----------------------------------------------------------------------------

(deftest absence-and-count-frames-never-read
  (testing "should not see: absence expected, identity does not apply"
    (let [{:keys [calls outcomes thrown]} (invoke ":alice should not see Checkout.submit" {:present? false :identity drifted})]
      (is (nil? thrown))
      (is (= [:visible?] (ops calls)))
      (is (= [] outcomes))))
  (testing "should see N: cardinality, not an element"
    (let [{:keys [calls outcomes thrown]} (invoke ":alice should see 1 Checkout.submit elements" {:identity drifted})]
      (is (nil? thrown))
      (is (= [:element-count] (ops calls)))
      (is (= [] outcomes)))))

;; -----------------------------------------------------------------------------
;; Pin (f): a missing element keeps the op's own error; the pre-read records
;; absent, which the lift drops on a failed step and keeps on a passed one
;; -----------------------------------------------------------------------------

(deftest missing-element-keeps-the-ops-own-error
  (let [{:keys [calls outcomes thrown]} (invoke ":alice clicks Checkout.submit" {:present? false :identity {:outcome :absent}})]
    (is (some? thrown))
    (is (= "no such element: #submit" (ex-message thrown)) "the op's error, not an identity one")
    (is (= [:computed-identity :click!] (ops calls)) "the read neither threw nor timed out")
    (is (= [[:identity/unverified :not-found-at-read]] (mapv (juxt :type :reason) outcomes)))
    (is (nil? (id/lift-findings outcomes :failed)) "op failed → no identity entry")
    (is (= [:identity/unverified] (mapv :type (id/lift-findings outcomes :passed)))
        "had the op then succeeded (late render), the occurrence is reported unverified")))

(deftest unverified-read-never-changes-the-step
  (let [{:keys [calls outcomes thrown]} (invoke ":alice clicks Checkout.submit"
                                                {:identity {:outcome :unverified :reason "element stale at read time"}})]
    (is (nil? thrown))
    (is (= [:computed-identity :click!] (ops calls)))
    (is (= ["element stale at read time"] (mapv :reason outcomes)))))

;; -----------------------------------------------------------------------------
;; :identity-drift :error (sl-9qli): the read polls within the step's
;; deadline, then the step FAILS with the finding (class :assertion) and the
;; op never runs. An unverified read does the same, as :observation (sl-mons);
;; an :absent pre-read keeps the op's own error. The harness's 150 ms deadline with
;; the 100 ms verify interval gives two passes; :timeout-ms widens it.
;; -----------------------------------------------------------------------------

(defn- reads [calls] (count (filter #(= :computed-identity (first %)) calls)))

(deftest error-level-drift-on-an-action-polls-then-fails-without-the-op
  (let [{:keys [calls outcomes thrown]} (invoke ":alice clicks Checkout.submit"
                                                {:identity drifted :level :error :timeout-ms 450})
        data (ex-data thrown)]
    (is (some? thrown) "the step fails")
    (is (= :identity/drift (:type data)) "the step's error IS the finding")
    (is (= :assertion (:error/class data)) "the witness answered; the answer missed the declaration")
    (is (= drift-line (ex-message thrown)) "message = the lint line, no occurrence count")
    (is (>= (reads calls) 3) "the read polled (3+ passes in 450 ms at 100 ms)")
    (is (not-any? #{:click!} (ops calls)) "the op never ran")
    (is (and (pos-int? (:attempts data)) (= (:attempts data) (reads calls))) "the poll's attempt count rides on the error")
    (is (nat-int? (:elapsed-ms data)))
    (is (= 450 (:deadline-ms data)))
    (testing "the finding still rides on the step (one per ref, not one per pass) — Tower P1"
      (let [lifted (id/lift-findings outcomes :failed)
            tally (id/aggregate-findings [{:identity-findings lifted}])]
        (is (= [:identity/drift] (mapv :type lifted)))
        (is (= 1 (count tally)))
        (is (= 1 (:occurrences (first tally))) "one lifted finding, however many passes read it")
        (is (= (str drift-line " (1 occurrence)") (id/format-lint (first tally))))))))

(deftest error-level-transient-drift-settles-and-the-op-runs-once
  (let [{:keys [calls outcomes thrown]} (invoke ":alice clicks Checkout.submit"
                                                {:identity [drifted drifted confirmed] :level :error :timeout-ms 1000})]
    (is (nil? thrown) "the label settled inside the deadline")
    (is (= 3 (reads calls)) "two drifted passes, then the confirming one")
    (is (= 1 (count (filter #{:click!} (ops calls)))) "the mutation ran exactly once, after the read confirmed")
    (is (= :click! (first (last calls))) "and after, not before")
    (is (nil? (id/lift-findings outcomes :passed)) "last record per ref is confirmed → nothing lifted")))

(deftest error-level-missing-fails-like-drift
  (let [{:keys [calls thrown]} (invoke ":alice clicks Checkout.submit" {:identity no-role :level :error})
        data (ex-data thrown)]
    (is (= :identity/missing (:type data)))
    (is (= :assertion (:error/class data)))
    (is (re-find #"^identity missing for Checkout.submit: declared button \"Place order\", found no role" (ex-message thrown)))
    (is (not-any? #{:click!} (ops calls)))))

(def ^:private unverified {:outcome :unverified :reason "element stale at read time"})
(def ^:private unverified-line
  "identity unverified for Checkout.submit: identity unverified — element stale at read time")

(deftest error-level-unverified-polls-then-fails-unobserved-without-the-op
  ;; sl-mons (Chair 11-21 11:20; Tower Q2): at :error a read that could not
  ;; be made retries within the step's deadline, as a drift does, then FAILS
  ;; the step before the op runs — class :observation (no answer existed),
  ;; so the scenario reads ERROR and the run exits 4
  (let [{:keys [calls outcomes thrown]} (invoke ":alice clicks Checkout.submit"
                                                {:identity unverified :level :error :timeout-ms 450})
        data (ex-data thrown)]
    (is (some? thrown) "the step fails")
    (is (= :identity/unverified (:type data)) "the step's error IS the finding")
    (is (= :observation (:error/class data)) "a measurement not made, not a finding that the element is wrong")
    (is (= unverified-line (ex-message thrown)))
    (is (>= (reads calls) 3) "the read polled (3+ passes in 450 ms at 100 ms)")
    (is (not-any? #{:click!} (ops calls)) "the op never ran")
    (is (and (pos-int? (:attempts data)) (= (:attempts data) (reads calls))))
    (is (= 450 (:deadline-ms data)))
    (is (= [:identity/unverified] (mapv :type (id/lift-findings outcomes :failed))) "the finding rides the step")))

(deftest error-level-unverified-that-recovers-within-the-deadline-passes
  (let [{:keys [calls outcomes thrown]} (invoke ":alice clicks Checkout.submit"
                                                {:identity [unverified unverified confirmed] :level :error :timeout-ms 1000})]
    (is (nil? thrown) "the read became possible inside the deadline")
    (is (= 3 (reads calls)) "two unverified passes, then the confirming one")
    (is (= 1 (count (filter #{:click!} (ops calls)))) "the op ran exactly once")
    (is (= :click! (first (last calls))) "after the read confirmed")
    (is (nil? (id/lift-findings outcomes :passed)) "last record per ref is confirmed → nothing lifted")))

(deftest error-level-unverified-on-a-verify-frame-polls-inside-the-frames-own-deadline
  (let [{:keys [calls thrown]} (invoke ":alice should see Checkout.submit"
                                       {:identity unverified :level :error :timeout-ms 450})
        data (ex-data thrown)]
    (is (= :identity/unverified (:type data)) "the unwrapped poll timeout is the finding")
    (is (= :observation (:error/class data)))
    (is (>= (reads calls) 3) "the frame's own poll retried the read — no second deadline")
    (is (not-any? #{:visible?} (ops calls)) "the oracle never ran on an unverified element")))

(deftest warn-level-unverified-is-unchanged
  (let [{:keys [calls thrown]} (invoke ":alice clicks Checkout.submit" {:identity unverified :level :warn})]
    (is (nil? thrown))
    (is (= [:computed-identity :click!] (ops calls)) "one read, no poll, the op ran")))

(deftest error-level-absent-keeps-the-ops-own-error-fail-fast
  (let [{:keys [calls thrown]} (invoke ":alice clicks Checkout.submit"
                                       {:present? false :identity {:outcome :absent} :level :error})]
    (is (= "no such element: #submit" (ex-message thrown)) "the op's error, not an identity one")
    (is (= [:computed-identity :click!] (ops calls)) "one read — a no-such-element on an action never polls")))

(deftest error-level-undeclared-and-warn-are-byte-identical
  (testing "undeclared ref at :error: exactly the op, no read"
    (let [{:keys [calls outcomes thrown]} (invoke ":alice clicks Checkout.email" {:identity drifted :level :error})]
      (is (nil? thrown))
      (is (= [:click!] (ops calls)))
      (is (= [] outcomes))))
  (testing "drift at :warn: records and acts, as before"
    (let [{:keys [calls thrown]} (invoke ":alice clicks Checkout.submit" {:identity drifted :level :warn})]
      (is (nil? thrown))
      (is (= [:computed-identity :click!] (ops calls))))))

(deftest error-level-drift-on-a-verify-frame-polls-inside-the-frames-own-deadline
  (let [{:keys [calls outcomes thrown]} (invoke ":alice should see Checkout.submit"
                                                {:identity drifted :level :error :timeout-ms 450})
        data (ex-data thrown)]
    (is (= :identity/drift (:type data)) "the unwrapped poll timeout is the finding")
    (is (= :assertion (:error/class data)))
    (is (= drift-line (ex-message thrown)))
    (is (>= (reads calls) 3) "the frame's own poll retried the read")
    (is (not-any? #{:visible?} (ops calls)) "the oracle never ran on a drifted element")
    (is (= [:identity/drift] (mapv :type (id/lift-findings outcomes :failed))))))

(deftest error-level-verify-frame-transient-drift-then-passes
  (let [{:keys [calls thrown]} (invoke ":alice should see Checkout.submit"
                                       {:identity [drifted confirmed] :level :error :timeout-ms 1000})]
    (is (nil? thrown))
    (is (= [:computed-identity :computed-identity :visible?] (ops calls)))))

(deftest error-level-verify-frame-later-non-identity-failure-keeps-that-error
  ;; Tower P2: earlier drifted passes, then the read confirms but the oracle
  ;; itself fails to the deadline. A drifted pass always throws before the
  ;; oracle, so the LAST pass that fails for a non-identity reason has a
  ;; confirmed read: the step's error is that failure (the ordinary poll
  ;; timeout, class :assertion), and the lift rule's last-record-per-ref
  ;; makes the confirmed read the step's identity truth — the earlier
  ;; transient drift is not reported, exactly as at :warn.
  (let [{:keys [calls outcomes thrown]} (invoke ":alice should see Checkout.submit"
                                                {:identity [drifted confirmed] :level :error
                                                 :present? false :timeout-ms 350})
        data (ex-data thrown)]
    (is (= :step/poll-timeout (:type data)) "the oracle's own timeout, not an identity error")
    (is (= :assertion (:error/class data)))
    (is (= :browser/assertion-failed (get-in data [:last-error :type])) "the last error is the oracle's")
    (is (some #{:visible?} (ops calls)) "the oracle ran once the read confirmed")
    (is (= [:identity/drift :identity/confirmed] (distinct (map :type outcomes))) "both records were made")
    (is (nil? (id/lift-findings outcomes :failed)) "last record per ref = confirmed → nothing lifted")))
