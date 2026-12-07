(ns shiftlefter.demo.fixture.playground-e2e-test
  "The locator playground's gated self-check (sl-73wa), on both backends:

   1. every SUPPORTED case resolves BY ITS OWN BINDING to exactly one element
      whose data-sl-element is the case's; address cases through the
      resolver with the shipped glossary;
   2. the locators page's \"what survives what\" table, MEASURED: every case
      under every ?change=, the outcome asserted equal to the declared
      `:survives` set;
   3. every declared identity on the elements page equals the computed
      role and accessible name the browser reports, read through the
      IBrowser identity op on both backends (sl-37b2).

   PLANNED, UNSUPPORTED and INCIDENTAL cases are never asserted here — they
   are observed in the evidence pass that the PRESENT carries.

   Gated like the other live suites (SHIFTLEFTER_LIVE_WEBDRIVER /
   SHIFTLEFTER_LIVE_PLAYWRIGHT); self-skips green otherwise."
  (:require [clojure.test :refer [deftest is testing]]
            [shiftlefter.browser.locators :as locators]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.demo.fixture.playground :as pg]
            [shiftlefter.demo.fixture.playground.common :as c]
            [shiftlefter.examples.e2e-helpers :as h]
            [shiftlefter.intent.identity :as id]))

(def ^:private intents-dir "test/fixtures/playground/intents")

(defn- target [binding] (locators/resolve-locator binding))

(defn- resolve-binding
  "{:count n :element slug-or-nil} for a raw binding on the live page."
  [browser binding]
  (let [t (target binding)
        n (bp/element-count browser t)]
    {:count n
     :element (when (= 1 n) (bp/get-attribute browser t "data-sl-element"))}))

(defn- supported [page] (filter #(and (= page (:page %)) (= :supported (:support %))) pg/cases))

(defn- check-binding-cases [browser page]
  (doseq [{:keys [case element binding] :as k} (filter :binding (supported page))]
    (testing case
      (is (= {:count (or (:count k) 1) :element element} (resolve-binding browser binding))
          (str case " must resolve by " (pr-str binding) " to exactly its element")))))

(defn- check-address-cases [browser resolve]
  (doseq [{:keys [case address expect]} (filter :address (supported :nesting))]
    (testing case
      (let [r (resolve address)]
        (is (nil? (h/error-type r)) (str case ": " address " must resolve"))
        (cond
          (:count expect)    (is (= (:count expect) (count r)) (str case " fan-out count"))
          (:count-in expect) (is (contains? (:count-in expect) (count r)) (str case " count in " (:count-in expect)))
          (:text expect)     (is (= (:text expect) (h/text-of browser r)) (str case " text")))))))

(defn- survival-row
  "Measured survival of one locators case under one change."
  [browser {:keys [element binding]}]
  (let [{:keys [count] el :element} (resolve-binding browser binding)]
    (cond (and (= 1 count) (= el element)) :survives
          (= 1 count) :wrong-element
          (zero? count) :breaks
          :else :ambiguous)))

(defn- check-survival-table
  "Open the locators page under every change and assert measured == declared."
  [adapter members]
  (let [table (atom [])]
    (doseq [change c/changes]
      (h/run-against*
       {:intents-dir intents-dir :pages [:playground]
        :path (str "/playground/locators?change=" (name change))
        :adapter adapter :members members}
       (fn [{:keys [browser]}]
         (doseq [{:keys [case survives] :as k} (filter #(= :locators (:page %)) pg/cases)]
           (let [measured (survival-row browser k)
                 declared (if (contains? survives change) :survives :breaks)]
             (swap! table conj [case (name change) measured])
             (testing (str case " under " (name change))
               (is (= declared measured))))))))
    (println (str "\n[playground] survival table (" (name adapter) (when members (str " " (name members))) "): "
                  (count @table) " measurements"))
    (doseq [[case change outcome] @table] (println (format "  %-32s %-12s %s" case change (name outcome))))))

(defn- check-pages [adapter members]
  (h/run-against* {:intents-dir intents-dir :pages [:playground] :path "/playground/locators" :adapter adapter :members members}
                  (fn [{:keys [browser]}] (check-binding-cases browser :locators)))
  (h/run-against* {:intents-dir intents-dir :pages [:playground] :path "/playground/elements" :adapter adapter :members members}
                  (fn [{:keys [browser]}] (check-binding-cases browser :elements)))
  (h/run-against* {:intents-dir intents-dir :pages [:playground] :path "/playground/nesting" :adapter adapter :members members}
                  (fn [{:keys [browser resolve]}] (check-address-cases browser resolve))))

;; -----------------------------------------------------------------------------

(deftest ^:e2e supported-cases-resolve-etaoin
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (check-pages :etaoin nil)))

(deftest ^:e2e survival-table-etaoin
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (check-survival-table :etaoin nil)))

(deftest ^:e2e supported-cases-resolve-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (doseq [members [:found :current]]
      (testing (str ":members " members) (check-pages :playwright members)))))

(deftest ^:e2e survival-table-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (check-survival-table :playwright :found)))

;; -----------------------------------------------------------------------------
;; Declared identity == computed identity, through the IBrowser op on BOTH
;; backends (sl-37b2; the sl-81p9 read, promoted from a raw etaoin call).
;; The elements page tags every control with the role and accessible name
;; Chrome computes; the op must read the same pair, the untagged kinds must
;; read the absence pair, and a wrong declaration must come back as drift.
;; -----------------------------------------------------------------------------

(def ^:private engine-disagreements
  "Cases where Playwright's role engine and Chrome's accessibility tree give
   DIFFERENT roles for the same control, so no single declaration confirms on
   both backends: `<input type=file>` is a button to Chrome and a textbox to
   Playwright. Excluded from the Playwright pass; the elements page keeps
   Chrome's answer as its tag."
  #{"elements.input-file"})

(defn- identity-cases
  "The elements-page cases whose tagged role is one an author may declare,
   each with the pair an author WOULD declare: the role, and the name only
   when the control has one (a blank :name cannot be declared)."
  [adapter]
  (->> pg/cases
       (filter #(and (= :elements (:page %)) (:binding %) (contains? id/aria-roles (:role %))))
       (remove #(and (= :playwright adapter) (engine-disagreements (:case %))))
       (map (fn [{:keys [role name] :as k}]
              (assoc k :declared (cond-> {:role role}
                                   (id/normalize-name name) (assoc :name (id/normalize-name name))))))))

(defn- absence-cases
  "Tagged generic/none: the absence pair under any declaration."
  []
  (filter #(and (= :elements (:page %)) (:binding %) (contains? #{"generic" "none"} (:role %)))
          pg/cases))

(defn- check-identity-reads [browser adapter]
  (testing "every declarable kind confirms its tagged pair, through the declared hint"
    (doseq [{:keys [case binding declared]} (identity-cases adapter)]
      (testing case
        (let [out (bp/computed-identity browser (target binding) declared)]
          (is (= :read (:outcome out)) (str case ": " (pr-str out)))
          (is (nil? (id/compare-identity case :web declared out))
              (str case ": declared " (pr-str declared) ", read " (pr-str out)))))))
  (testing "every declarable kind reads its tagged pair with a WRONG hint (the real read, no confirm shortcut)"
    (doseq [{:keys [case binding role name]} (identity-cases adapter)]
      (testing case
        (let [out (bp/computed-identity browser (target binding) {:name "not the name"})]
          (is (= :read (:outcome out)) (str case ": " (pr-str out)))
          (is (= role (id/canonical-role (:role out))) (str case ": role, read " (pr-str out)))
          ;; Chrome's computed label is the tag; Playwright names some
          ;; containers (a row) from their content where Chrome says "". The
          ;; role is the cross-engine fact; the name is asserted where the
          ;; tag has one.
          (when (id/normalize-name name)
            (is (= (id/normalize-name name) (id/normalize-name (:name out))) (str case ": name, read " (pr-str out))))))))
  (testing "a wrong declared name is drift, naming what is there"
    (let [{:keys [binding role name]} (first (filter #(id/normalize-name (:name %)) (identity-cases adapter)))
          f (id/compare-identity "Elements.x" :web {:role role :name "Not this"}
                                 (bp/computed-identity browser (target binding) {:role role :name "Not this"}))]
      (is (= :identity/drift (:type f)))
      (is (= {:role role :name name} (:found f)))))
  (testing "the untagged kinds read the absence pair: a finding under any declaration"
    (doseq [{:keys [case binding]} (absence-cases)]
      (testing case
        (let [out (bp/computed-identity browser (target binding) {:role "button"})]
          (is (= :read (:outcome out)))
          (is (= :identity/missing (:type (id/compare-identity case :web {:role "button"} out))))))))
  (testing "a target that matches nothing is :absent, never a throw or a wait"
    (let [t0 (System/nanoTime)
          out (bp/computed-identity browser (target {:css "#no-such-thing-here"}) {:role "button" :name "x"})]
      (is (= {:outcome :absent} out))
      (is (< (/ (- (System/nanoTime) t0) 1e6) 2000.0) "non-waiting"))))

(deftest ^:e2e computed-identity-reads-the-elements-page-etaoin
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (h/run-against* {:intents-dir intents-dir :pages [:playground] :path "/playground/elements"}
                    (fn [{:keys [browser]}] (check-identity-reads browser :etaoin)))))

(deftest ^:e2e computed-identity-reads-the-elements-page-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (h/run-against* {:intents-dir intents-dir :pages [:playground] :path "/playground/elements" :adapter :playwright}
                    (fn [{:keys [browser]}] (check-identity-reads browser :playwright)))))
