(ns shiftlefter.runner.config-truth-test
  "CLI-level pins for the config-truth class (sl-a7sx — 0.5.6 Warden fix
   wave 1, findings W-B1 / W-B2 / W33 / W23): every config shape the 0.5.6
   entries advertise reaches the ADVERTISED planning error on BOTH surfaces
   (`sl run --dry-run` and `sl orient`) instead of a crash (exit 3) or a
   lie (dry-run green, then exit 1 live). Each test drives a real temp
   project through `runner/execute!` or `core/dispatch` — the unit-level
   `normalize` pins in config_test never exercised the wiring, which is
   exactly where the audit found the crashes.

   Surfaces and their exit ladders: the runner exits 2 for a planning
   error; `orient` exits 1 for a projection :status :error (its own
   documented ladder — 2 there means an ambiguous context)."
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [shiftlefter.adapters.registry :as adapters]
            [shiftlefter.core :as core]
            [shiftlefter.project-context :as project-context]
            [shiftlefter.project-projection :as projection]
            [shiftlefter.runner.core :as runner]
            [shiftlefter.stepengine.registry :as registry]))

(defn- clean-registry-fixture [f]
  (registry/clear-registry!)
  (f)
  (registry/clear-registry!))

(use-fixtures :each clean-registry-fixture)

;; example-02's feature: builtin browser steps only — the shape the audit
;; matrix drove (a project with no stepdefs of its own).
(def ^:private browser-feature
  "examples/02-browser-zero-code/sl/features/login.feature")

(defn- with-project
  "Write an sl/-layout temp project holding `config` beside an EMPTY steps
   dir and the builtin-browser feature; call `f` with the paths; clean up."
  [config f]
  (let [dir (str (fs/create-temp-dir {:prefix "sl-config-truth-"}))
        sl-dir (fs/path dir "sl")
        feature (fs/path sl-dir "features" "login.feature")]
    (try
      (fs/create-dirs (fs/path sl-dir "steps"))
      (fs/create-dirs (fs/parent feature))
      (fs/copy browser-feature feature)
      (spit (str (fs/path sl-dir "shiftlefter.edn")) (pr-str config))
      (f {:dir dir
          :config-path (str (fs/path sl-dir "shiftlefter.edn"))
          :steps (str (fs/path sl-dir "steps"))
          :feature (str feature)})
      (finally
        (fs/delete-tree dir)))))

(defn- run-dry-edn
  "`sl run --dry-run --edn` through execute!; returns the parsed first
   stdout form, stderr, and the result map."
  [{:keys [config-path steps feature]}]
  (let [out (java.io.StringWriter.)
        err (java.io.StringWriter.)
        result (binding [*out* out *err* err]
                 (runner/execute! {:paths [feature]
                                   :config-path config-path
                                   :step-paths [steps]
                                   :dry-run true
                                   :edn true
                                   :no-color true}))]
    {:result result
     :summary (edn/read-string (str out))
     :err (str err)}))

(defn- planning-error-types [summary]
  (mapv :type (get-in summary [:planning :errors])))

(defn- orient
  "`sl orient -c <config>` through core/dispatch; returns exit code + thin
   render."
  [{:keys [config-path]}]
  (let [out (java.io.StringWriter.)
        code (binding [*out* out *err* (java.io.StringWriter.)]
               (core/dispatch ["orient" "-c" config-path]))]
    {:code code :out (str out)}))

(defn- projection-of [{:keys [config-path]}]
  (projection/build-projection
   (project-context/resolve {:config-path config-path})))

;; sl-a55s C2: the zero-interfaces WARN tells the reader to "Add one (e.g.
;; {:interfaces {:web :default}})". A hint that does not work is a lie in a
;; never-guess tool — so the EXACT snippet is driven through both surfaces.
(deftest zero-interfaces-hint-is-true
  (with-project {:interfaces {:web :default}}
    (fn [p]
      (let [proj (projection-of p)
            web (first (filter #(= :web (:name %)) (:interfaces proj)))]
        (testing "the hinted snippet loads and yields a configured :web interface"
          (is (= :ok (:status proj)))
          (is (some? web) "a :web instance is configured")
          (is (= :web (:type web)))
          (is (not-any? #(= :config/zero-interfaces (:type %)) (:diagnostics proj))
              "and the WARN it answers is gone"))
        (testing "and the same browser feature that exited 2 under zero
                  interfaces now plans"
          (let [{:keys [result summary]} (run-dry-edn p)]
            (is (= 0 (:exit-code result)))
            (is (empty? (get-in summary [:planning :suite-lint-issues])))))))))

;; A feature that binds AND runs without any interface — for the W23 live
;; run that must still write the reports the dry run only notices.
(def ^:private simple-feature "test/fixtures/features/simple.feature")
(def ^:private fixture-steps "test/fixtures/steps/")

(defn- run-captured
  "execute! with `opts`, capturing stdout+stderr; returns {:result :out :err}."
  [opts]
  (let [out (java.io.StringWriter.)
        err (java.io.StringWriter.)
        result (binding [*out* out *err* err]
                 (runner/execute! (merge {:no-color true} opts)))]
    {:result result :out (str out) :err (str err)}))

(defn- notice-lines [err]
  (filterv #(str/starts-with? % "dry run: report(s) not written")
           (str/split-lines err)))

;; -----------------------------------------------------------------------------
;; W-B1 — :interfaces nil is the twin of {} (explicitly ZERO interfaces)
;; -----------------------------------------------------------------------------

(deftest interfaces-nil-is-the-twin-of-empty-map
  (testing "dry-run: nil and {} both fail suite-lint with
            :stepdef/undefined-interface (exit 2) — before the fix nil
            passed dry-run green and the live run exited 1 with
            :browser/no-session, a verdict about the app for a config error"
    (doseq [ifaces [nil {}]]
      (with-project {:interfaces ifaces}
        (fn [p]
          (let [{:keys [result summary]} (run-dry-edn p)]
            (is (= 2 (:exit-code result)) (str "interfaces " (pr-str ifaces)))
            (is (= :planning-failed (:run/status summary)))
            (is (some #(= :stepdef/undefined-interface (:type %))
                      (get-in summary [:planning :suite-lint-issues]))
                "the lint issue rides the planning block's :suite-lint-issues"))))))
  ;; sl-a55s (Chair ruling 2026-09-21, "orient stays in its lane"): the two
  ;; surfaces above and below no longer answer the same question, so they
  ;; cannot disagree. dry-run = the features against the project (it exits
  ;; 2 above); orient = the project WITHOUT the features. Orient does not
  ;; read features, so it never emits :stepdef/undefined-interface — a fact
  ;; about MATCHED stepdefs — and it never claims the project is clean as a
  ;; whole. What it CAN say without a feature: zero interface instances are
  ;; configured, so no interface-typed step can plan — one WARN, status and
  ;; exit code untouched. This test used to pin the old parity (both quiet,
  ;; "Accepted project truth loads clean" beside an exit-2 dry-run).
  (testing "orient: nil and {} produce the SAME projection — status :ok,
            exactly one :config/zero-interfaces WARN, no corpus-relative
            lint, and no whole-project verdict in the render"
    (with-project {:interfaces nil}
      (fn [nil-p]
        (with-project {:interfaces {}}
          (fn [empty-p]
            (let [a (projection-of nil-p)
                  b (projection-of empty-p)]
              (is (= :ok (:status a) (:status b)) "a WARN never flips :status")
              (is (= [] (:interfaces a) (:interfaces b)))
              (is (= [[:config/zero-interfaces :warn :config]]
                     (mapv (juxt :type :severity :stage) (:diagnostics a))
                     (mapv (juxt :type :severity :stage) (:diagnostics b))))
              (doseq [{:keys [code out]} [(orient nil-p) (orient empty-p)]]
                (is (= 0 code) "orient's exit code does not change for the WARN")
                (is (str/includes? out "[warn/config] :config/zero-interfaces"))
                (is (str/includes? out "no interface-typed step can plan"))
                (is (str/includes? out "Not checked: your features"))
                (is (str/includes? out "`sl run --dry-run`"))
                (is (str/includes? out "Project checks: ok"))
                (is (not (str/includes? out "loads clean"))
                    "no sentence reads as a verdict on the whole project")
                (is (not (str/includes? out "undefined-interface"))))))))))
  (testing "a CONFIGURED interface set never sees the WARN"
    (with-project {:interfaces {:web {:type :web :adapter :etaoin}}}
      (fn [p]
        (is (not-any? #(= :config/zero-interfaces (:type %))
                      (:diagnostics (projection-of p))))))))

;; -----------------------------------------------------------------------------
;; W-B2 — a present-but-non-map :interfaces reaches :config/invalid-interfaces
;; -----------------------------------------------------------------------------

(deftest non-map-interfaces-is-a-planning-error-on-both-surfaces
  (testing "run --dry-run: exit 2 naming :config/invalid-interfaces — was
            exit 3 (nth / Character→Map$Entry / ISeq-from-Keyword crashes)
            because the adapter probe ran before normalize's errors were
            consumed"
    (doseq [bad [[:web] "web" :default]]
      (with-project {:interfaces bad}
        (fn [p]
          (let [{:keys [result summary err]} (run-dry-edn p)]
            (is (= 2 (:exit-code result)) (str "interfaces " (pr-str bad)))
            (is (= [:config/invalid-interfaces] (planning-error-types summary)))
            (is (str/includes? (-> summary :planning :errors first :message)
                               (pr-str bad))
                "the message quotes the found value")
            (is (not (str/includes? err "crash"))))))))
  (testing "orient: exit 1 (projection :error) with the [error/config] line —
            was exit 3 with a raw stack trace through configured-types"
    (with-project {:interfaces [:web]}
      (fn [p]
        (let [{:keys [code out]} (orient p)]
          (is (= 1 code))
          (is (str/includes? out "[error/config] :config/invalid-interfaces"))
          (is (str/includes? out "interfaces: 0")
              "renders the rest against zero interfaces"))))))

;; -----------------------------------------------------------------------------
;; W33 — the retired type-keyed :verbs map reaches :config/invalid-glossaries
;; -----------------------------------------------------------------------------

(def ^:private legacy-verbs-map {:web "glossary/verbs/web.edn"})

(deftest retired-verbs-map-is-a-planning-error-on-both-surfaces
  ;; sl-6wh9: the W33 repro used to run as a Shifted/Vanilla twin; the
  ;; Vanilla arm is RETIRED with the mode (there is one run path now). The
  ;; block-present / block-absent pair below pins that presence means
  ;; nothing on this path.
  (testing "run --dry-run, with and without an :enforcement block: exit 2
            quoting the found value and naming the path-list form — was
            exit 3 (MapEntry as-file coercion) because the resolver ran
            before normalize"
    (doseq [cfg [{:enforcement {} :glossaries {:verbs legacy-verbs-map}}
                 {:glossaries {:verbs legacy-verbs-map}}]]
      (with-project cfg
        (fn [p]
          (let [{:keys [result summary]} (run-dry-edn p)
                msg (-> summary :planning :errors first :message)]
            (is (= 2 (:exit-code result)) (pr-str cfg))
            (is (= [:config/invalid-glossaries] (planning-error-types summary)))
            (is (str/includes? msg (pr-str legacy-verbs-map)))
            (is (str/includes? msg "{:verbs [\"glossary/verbs/web.edn\"]}")
                "names the list form the user should write"))))))
  (testing "a string :verbs is the same planning error (it used to iterate
            the string's characters)"
    (with-project {:glossaries {:verbs "glossary/verbs/web.edn"}}
      (fn [p]
        (let [{:keys [result summary]} (run-dry-edn p)]
          (is (= 2 (:exit-code result)))
          (is (= [:config/invalid-glossaries] (planning-error-types summary)))))))
  (testing "orient (the strict loader): exit 1 with the
            [error/config] line — was a raw trace through normalize-path"
    (with-project {:enforcement {} :glossaries {:verbs legacy-verbs-map}}
      (fn [p]
        (let [{:keys [code out]} (orient p)]
          (is (= 1 code))
          (is (str/includes? out "[error/config] :config/invalid-glossaries")))))))

;; -----------------------------------------------------------------------------
;; W23 — dry-run + CONFIG-declared reports: noticed, not written (F8 reversed)
;; -----------------------------------------------------------------------------

(def ^:private report-config
  ;; The shape `sl init` scaffolds — the config mirror F8's flag-only
  ;; refusal never saw.
  {:runner {:step-paths ["steps/"]
            :report {:html "report.html" :junit-xml "results.xml"}}})

(deftest dry-run-with-config-declared-reports-proceeds-with-a-notice
  (with-project report-config
    (fn [{:keys [dir config-path]}]
      (let [html (fs/path dir "sl" "report.html")
            junit (fs/path dir "sl" "results.xml")
            base {:paths [simple-feature] :step-paths [fixture-steps]
                  :config-path config-path}]
        (testing "--edn: exit 0, :run/status :dry-run, the additive
                  :run/reports-not-written vector of KINDS, no files —
                  before the fix: success line, exit 0, silence, no file"
          (let [{:keys [result out]} (run-captured (assoc base :dry-run true :edn true))
                summary (edn/read-string out)]
            (is (= 0 (:exit-code result)))
            (is (= :dry-run (:run/status summary)))
            (is (= [:html :junit-xml] (:run/reports-not-written summary)))
            (is (not (fs/exists? html)))
            (is (not (fs/exists? junit)))))
        (testing "console: exactly ONE stderr notice naming both resolved paths"
          (let [{:keys [result err]} (run-captured (assoc base :dry-run true))
                notices (notice-lines err)]
            (is (= 0 (:exit-code result)))
            (is (str/includes? err "bound successfully (dry run)"))
            (is (= 1 (count notices)))
            ;; canonicalize: the notice names the RESOLVED path (macOS
            ;; /private/var vs the temp dir's /var spelling)
            (is (str/includes? (first notices)
                               (str "html " (fs/canonicalize html))))
            (is (str/includes? (first notices)
                               (str "junit-xml " (fs/canonicalize junit))))
            (is (not (fs/exists? html)))))
        (testing "a LIVE run with the same config still writes both files —
                  the mirror is a real path, the notice is not a refusal"
          (let [{:keys [result err]} (run-captured base)]
            (is (= 0 (:exit-code result)))
            (is (empty? (notice-lines err)))
            (is (fs/exists? html))
            (is (fs/exists? junit))))))))

(deftest dry-run-without-declared-reports-is-byte-identical
  (testing "no report declared → no key, no notice (the goldens' shape)"
    (with-project {:runner {:step-paths ["steps/"]}}
      (fn [{:keys [config-path]}]
        (let [base {:paths [simple-feature] :step-paths [fixture-steps]
                    :config-path config-path :dry-run true}
              {:keys [out]} (run-captured (assoc base :edn true))
              {:keys [err]} (run-captured base)]
          (is (not (contains? (edn/read-string out) :run/reports-not-written)))
          (is (empty? (notice-lines err))))))))

;; -----------------------------------------------------------------------------
;; sl-3bqv — framework-owned closed sets error instead of ignoring
;; -----------------------------------------------------------------------------

(deftest svo-level-typo-is-a-planning-error-on-both-surfaces
  (testing "run --dry-run: :warm → exit 2 naming :config/invalid-enforcement-level with
            did-you-mean — used to flow through as non-blocking"
    (with-project {:enforcement {:unknown-subject :warm}}
      (fn [p]
        (let [{:keys [result summary]} (run-dry-edn p)
              msg (-> summary :planning :errors first :message)]
          (is (= 2 (:exit-code result)))
          (is (= [:config/invalid-enforcement-level] (planning-error-types summary)))
          (is (str/includes? msg "did you mean :warn?"))))))
  (testing "orient: exit 1 with the [error/config] line"
    (with-project {:enforcement {:unknown-verb :errror}}
      (fn [p]
        (let [{:keys [code out]} (orient p)]
          (is (= 1 code))
          (is (str/includes? out "[error/config] :config/invalid-enforcement-level")))))))

(deftest hook-entry-unknown-key-is-a-planning-error
  (testing "an unknown key in a hooks.clj entry → exit 2 :hooks/unknown-key
            (was stripped silently)"
    (with-project {:runner {:step-paths ["steps/"]}}
      (fn [{:keys [dir] :as p}]
        (spit (str (fs/path dir "sl" "hooks.clj"))
              "(ns hooks)\n(def hooks [{:name \"a\" :before (fn [_] nil) :requires_serial true}])")
        (let [{:keys [result summary]} (run-dry-edn p)]
          (is (= 2 (:exit-code result)))
          (is (= [:hooks/unknown-key] (planning-error-types summary)))
          (is (str/includes? (-> summary :planning :errors first :message) ":requires_serial")))))))

;; -----------------------------------------------------------------------------
;; sl-avs7 — the documented-for-two-releases map-shaped etaoin :size reaches
;; :config/invalid-adapter-opts at planning (exit 2), not provisioning (exit 4)
;; -----------------------------------------------------------------------------

(deftest map-shaped-etaoin-size-is-a-planning-error
  (testing "run --dry-run: exit 2 naming :config/invalid-adapter-opts with the
            found value and the [width height] suggestion — was exit 4
            ('nth not supported on this type: PersistentArrayMap' from inside
            etaoin at browser provisioning, counted as an error scenario)"
    (with-project {:interfaces {:web {:type :web :adapter :etaoin
                                      :config {:headless true
                                               :adapter-opts {:size {:width 1280 :height 720}}}}}}
      (fn [p]
        (let [{:keys [result summary err]} (run-dry-edn p)
              message (-> summary :planning :errors first :message)]
          (is (= 2 (:exit-code result)))
          (is (= [:config/invalid-adapter-opts] (planning-error-types summary)))
          (is (str/includes? message "{:width 1280, :height 720}"))
          (is (str/includes? message "did you mean [1280 720]?"))
          (is (not (str/includes? err "PersistentArrayMap")))))))
  (testing "the vector form passes the config stage (whatever the dry run
            then says about the suite, it is not a config error)"
    (with-project {:interfaces {:web {:type :web :adapter :etaoin
                                      :config {:headless true
                                               :adapter-opts {:size [1280 720]}}}}}
      (fn [p]
        (let [{:keys [summary]} (run-dry-edn p)]
          (is (not (some #{:config/invalid-adapter-opts} (planning-error-types summary)))))))))

;; -----------------------------------------------------------------------------
;; sl-djlc — an unknown interface key is a planning error on both surfaces,
;; before any browser (the pure cases: config_interface_keys_test.clj)
;; -----------------------------------------------------------------------------

(deftest unknown-interface-key-is-a-planning-error-on-both-surfaces
  (doseq [[what iface fragment]
          [["a stale key under :config"
            {:type :web :adapter :playwright :config {:pruning :found}}
            "Interface :web :config has unknown key :pruning"]
           ["a misspelt key under :config"
            {:type :web :adapter :playwright :config {:member :found}}
            "did you mean :members?"]
           ["another adapter's key"
            {:type :web :adapter :etaoin :config {:members :current}}
            ":members is read by the :playwright adapter, not by :etaoin"]
           ["an adapter key written on the entry"
            {:type :web :adapter :playwright :members :found}
            ":members belongs under :config"]]]
    (testing (str what ": run --dry-run exits 2 naming :config/unknown-interface-key")
      (with-project {:interfaces {:web iface}}
        (fn [p]
          (let [{:keys [result summary]} (run-dry-edn p)]
            (is (= 2 (:exit-code result)))
            (is (= [:config/unknown-interface-key] (planning-error-types summary)))
            (is (str/includes? (-> summary :planning :errors first :message) fragment))))))
    (testing (str what ": orient exits 1 with the [error/config] line")
      (with-project {:interfaces {:web iface}}
        (fn [p]
          (let [{:keys [code out]} (orient p)]
            (is (= 1 code))
            (is (str/includes? out "[error/config] :config/unknown-interface-key"))
            (is (str/includes? out fragment)))))))
  (testing "the right shape passes the config stage"
    (with-project {:interfaces {:web {:type :web :adapter :playwright
                                      :config {:headless true :members :found}}}}
      (fn [p]
        (let [{:keys [summary]} (run-dry-edn p)]
          (is (not (some #{:config/unknown-interface-key} (planning-error-types summary)))))))))

;; sl-0jjj — an :adapter-opts key the adapter does not read is a planning
;; error on both surfaces (the pure cases: config_interface_keys_test.clj)
(deftest unknown-adapter-opt-is-a-planning-error-on-both-surfaces
  (let [iface {:type :web :adapter :etaoin :config {:headless true :adapter-opts {:channel "chrome"}}}
        fragment ":channel is read by the :playwright adapter, not by :etaoin"]
    (testing "run --dry-run exits 2 naming :config/unknown-adapter-opt"
      (with-project {:interfaces {:web iface}}
        (fn [p]
          (let [{:keys [result summary]} (run-dry-edn p)]
            (is (= 2 (:exit-code result)))
            (is (= [:config/unknown-adapter-opt] (planning-error-types summary)))
            (is (str/includes? (-> summary :planning :errors first :message) fragment))))))
    (testing "orient exits 1 with the [error/config] line"
      (with-project {:interfaces {:web iface}}
        (fn [p]
          (let [{:keys [code out]} (orient p)]
            (is (= 1 code))
            (is (str/includes? out "[error/config] :config/unknown-adapter-opt"))
            (is (str/includes? out fragment))))))))

;; sl-j2c3 (a), parity rule 1: an adapter that is supported but whose
;; dependency is not reachable is a fact about the config and the classpath,
;; no feature needed, so the projection reports it exactly as the run does.

(deftest adapter-not-bundled-is-the-same-error-on-both-surfaces
  (let [config {:interfaces {:web {:type :web :adapter :playwright}}}]
    (testing "the dependency NOT reachable now: run --dry-run exits 2, orient
              exits 1, and the two carry the same error type and message"
      (with-redefs [adapters/class-available? (constantly false)]
        (with-project config
          (fn [p]
            (let [{:keys [result summary]} (run-dry-edn p)
                  run-err (-> summary :planning :errors first)
                  {:keys [code out]} (orient p)
                  proj (projection-of p)
                  proj-err (first (filter #(= :config/adapter-not-bundled (:type %))
                                          (:diagnostics proj)))]
              (is (= 2 (:exit-code result)))
              (is (= [:config/adapter-not-bundled] (planning-error-types summary)))
              (is (= 1 code))
              (is (str/includes? out "[error/config] :config/adapter-not-bundled"))
              (is (= :error (:status proj)))
              (is (= :error (:severity proj-err)))
              (is (= :config (:stage proj-err)))
              (is (= (:message run-err) (:message proj-err))
                  "one fn, one message")
              (is (= (:data run-err) (:data proj-err))))))))
    (testing "the SAME config with the dependency reachable now: neither
              surface reports it. The probe asks the classpath at each call
              (Chair's condition: what is reachable now, not what the jar
              was built with), so flipping it flips both surfaces"
      (with-redefs [adapters/class-available? (constantly true)]
        (with-project config
          (fn [p]
            (let [{:keys [summary]} (run-dry-edn p)
                  proj (projection-of p)]
              (is (not (some #{:config/adapter-not-bundled}
                             (planning-error-types summary))))
              (is (not (some #(= :config/adapter-not-bundled (:type %))
                             (:diagnostics proj)))))))))
    (testing "normalize's errors come first on both surfaces (the run's order)"
      (with-redefs [adapters/class-available? (constantly false)]
        (with-project {:interfaces {:web {:type :web :adapter :playwright
                                          :config {:pruning :found}}}}
          (fn [p]
            (let [{:keys [summary]} (run-dry-edn p)
                  proj (projection-of p)]
              (is (= [:config/unknown-interface-key :config/adapter-not-bundled]
                     (planning-error-types summary)))
              (is (= [:config/unknown-interface-key :config/adapter-not-bundled]
                     (->> (:diagnostics proj)
                          (filter #(= :error (:severity %)))
                          (filter #(= :config (:stage %)))
                          (mapv :type)))))))))))

;; sl-j2c3 (b), parity rule 2: the projection does not read the features and
;; says so. The human line is sl-a55s's; the machine form is this key.

;; sl-j2c3 round 2 (Chair 2026-11-18): `sl orient --edn` exits 1 when the
;; projection's status is :error, as the human form always has. It still
;; prints the whole value.

(deftest orient-edn-exits-1-on-an-error-projection-like-the-human-form
  (with-project {:interfaces {:web {:type :web :adapter :playwright
                                    :config {:pruning :found}}}}
    (fn [p]
      (let [out (java.io.StringWriter.)
            code (binding [*out* out *err* (java.io.StringWriter.)]
                   (core/dispatch ["orient" "--edn" "-c" (:config-path p)]))
            value (edn/read-string (str out))]
        (is (= 1 code))
        (is (= 1 (:code (orient p))) "the human form, same project")
        (is (= :error (:status value)) "the whole value is still printed")
        (is (some #(= :config/unknown-interface-key (:type %)) (:diagnostics value))))))
  (testing "a healthy project still exits 0 in both forms"
    (with-project {:interfaces {:web {:type :web :adapter :etaoin}}}
      (fn [p]
        (is (= 0 (:code (orient p))))
        (is (= 0 (binding [*out* (java.io.StringWriter.) *err* (java.io.StringWriter.)]
                   (core/dispatch ["orient" "--edn" "-c" (:config-path p)]))))))))

(deftest orient-says-features-are-not-checked-on-both-forms
  (with-project {:interfaces {:web {:type :web :adapter :etaoin}}}
    (fn [p]
      (testing "human: the scope line names the dry run"
        (let [{:keys [out]} (orient p)]
          (is (str/includes? out "Not checked: your features"))
          (is (str/includes? out "`sl run --dry-run`"))))
      (testing "--edn: the projection value carries :not-checked"
        (let [out (java.io.StringWriter.)
              code (binding [*out* out *err* (java.io.StringWriter.)]
                     (core/dispatch ["orient" "--edn" "-c" (:config-path p)]))
              value (edn/read-string (str out))]
          (is (= 0 code))
          (is (= [{:what :features :gate "sl run --dry-run"}]
                 (:not-checked value))))))))

;; sl-j2c3 (d), parity rule 4: a real run's HTML report carries the config
;; lints the console printed. The report script draws them from the data
;; island (pinned under node in report_smoke_test); this pins that the
;; island of a real PASSING run holds them, and that the JUnit file of the
;; same run carries them too.

(defn- html-island [path]
  (let [doc (slurp (str path))
        marker "id=\"run-data\">"
        start (long (+ (str/index-of doc marker) (count marker)))
        end (long (str/index-of doc "</script>" start))]
    (edn/read-string (subs doc start end))))

(deftest a-passing-runs-html-report-carries-the-config-lints
  ;; the lint here is the costume an adapter cannot wear: since sl-ev84 an
  ;; unknown top-level key is a planning error, not a lint
  (with-project (-> report-config
                    (assoc-in [:interfaces :sms] {:type :sms :adapter :sms-mock})
                    (assoc :costumes {:finance {:interface :sms}}))
    (fn [{:keys [dir config-path]}]
      (let [html (fs/path dir "sl" "report.html")
            junit (fs/path dir "sl" "results.xml")
            {:keys [result err]} (run-captured {:paths [simple-feature]
                                                :step-paths [fixture-steps]
                                                :config-path config-path})]
        (is (= 0 (:exit-code result)) "a lint never changes the verdict")
        (is (str/includes? err "Config warning: costume :finance is declared for interface :sms")
            "control: the console says it")
        (let [lints (get-in (html-island html) [:diagnostics :config-lints])]
          (is (= 1 (count lints)))
          (is (= ":config/costume-adapter-unsupported" (str (:type (first lints)))))
          (is (str/includes? (:message (first lints)) "cannot wear a costume"))
          (is (some? (get-in (first lints) [:def-site :file]))
              "the config file it came from, for the report to show"))
        (testing "and so does the JUnit file, as <system-err> on the feature
                  suite (round 2, shape ruled by the Chair 2026-11-18)"
          (let [xml (slurp (str junit))]
            (is (str/includes? xml "<system-err>"))
            (is (str/includes? xml "Config warning: costume :finance is declared for interface :sms"))))))))

;; -----------------------------------------------------------------------------
;; sl-74hq — a Playwright :members value it does not know is refused at
;; planning (exit 2), before any browser, wherever it is written
;; -----------------------------------------------------------------------------

(deftest an-unknown-playwright-members-value-is-a-planning-error
  (doseq [[where cfg] [["under :config" {:headless true :members :fast}]
                       ["under :adapter-opts" {:headless true :adapter-opts {:members :fast}}]]]
    (testing (str "run --dry-run, :members :fast " where)
      (with-project {:interfaces {:web {:type :web :adapter :playwright :config cfg}}}
        (fn [p]
          (let [{:keys [result summary]} (run-dry-edn p)]
            (is (= 2 (:exit-code result)))
            (is (= [:config/invalid-members] (planning-error-types summary)))))))))

;; -----------------------------------------------------------------------------
;; sl-nldc — a string element binding in a collection-owning intent is a
;; planning error with its file and line, not a step failure
;; -----------------------------------------------------------------------------

(deftest a-string-element-in-a-collection-owning-intent-is-a-planning-error
  (with-project {}
    (fn [{:keys [dir] :as p}]
      (let [idir (fs/path dir "sl" "glossary" "intents")]
        (fs/create-dirs idir)
        (spit (str (fs/path idir "feed.edn"))
              (pr-str {:intent "Feed"
                       :elements {:more {:bindings {:web "text=Load more"}}}
                       :collections {:posts {:intent "Post" :cardinality :many}}}))
        (spit (str (fs/path idir "post.edn"))
              (pr-str {:intent "Post" :root {:web {:css "article"}}
                       :elements {:title {:bindings {:web {:css "h2"}}}}})))
      (let [{:keys [result summary]} (run-dry-edn p)
            wrapper (->> summary :planning :errors (filter #(= :glossary/intents-load-failed (:type %))) first)
            e (->> (:errors wrapper) (filter #(= :intent/element-locator-unsupported (:type %))) first)]
        (is (= 2 (:exit-code result)))
        (is (some? wrapper) (pr-str (planning-error-types summary)))
        (is (some? e) (pr-str (:errors wrapper)))
        (is (str/ends-with? (str (get-in e [:def-site :file])) "feed.edn") "the file the author fixes")
        (is (str/includes? (str (:message e)) "Feed.more"))))))
