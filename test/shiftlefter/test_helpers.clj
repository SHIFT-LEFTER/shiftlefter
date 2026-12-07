(ns shiftlefter.test-helpers
  "Test instrumentation helpers for spec validation during tests.
   Instruments key namespaces so spec violations are caught at test time.

   Also the loud self-skip for tests whose prerequisite is not in the public
   tree (sl-v6x3): see `with-prerequisite`."
  (:require [babashka.fs :as fs]
            [clojure.spec.test.alpha :as stest]
            [clojure.spec.alpha :as s]
            [clojure.test :as t]))

;; -----------------------------------------------------------------------------
;; Namespaces to instrument
;; -----------------------------------------------------------------------------

(def instrumented-namespaces
  "Namespaces with fdefs to instrument during tests."
  '[shiftlefter.adapters.registry
    shiftlefter.doctor
    shiftlefter.gherkin.api
    shiftlefter.gherkin.compliance
    shiftlefter.gherkin.dialect
    shiftlefter.gherkin.io
    shiftlefter.gherkin.lexer
    shiftlefter.gherkin.parser
    shiftlefter.gherkin.pickler
    shiftlefter.gherkin.printer
    shiftlefter.graph
    ;; sl-hlkz: first fdef in shiftlefter.config (lint-config)
    shiftlefter.config
    ;; sl-yvaz: load-setup's fdef (::config — the resolved map :start gets)
    shiftlefter.runner.setup
    ;; sl-hse note: shiftlefter.stepengine.registry has an s/fdef on
    ;; register! that validates :svo structure (capture-refs are :$N,
    ;; :frame is required, etc.). Activation is held back: ~37 existing
    ;; test fixtures use old-shape :svo with literal objects and no
    ;; :frame, and Tier 0/2 already cover the load- and compile-time
    ;; failure paths. Activate via a follow-on after migrating those
    ;; fixtures.
    ])

;; -----------------------------------------------------------------------------
;; Instrumentation API
;; -----------------------------------------------------------------------------

(defn instrument-all
  "Instrument all fdefs in key namespaces. Call before tests.
   Returns the list of instrumented function symbols."
  []
  (s/check-asserts true)
  (doseq [ns-sym instrumented-namespaces]
    (require ns-sym))
  (let [syms (stest/enumerate-namespace instrumented-namespaces)]
    (stest/instrument syms)))

(defn unstrument-all
  "Remove instrumentation. Call after tests."
  []
  (s/check-asserts false)
  (stest/unstrument))

(defn with-instrumentation
  "Fixture for use with clojure.test use-fixtures :once.
   Example: (use-fixtures :once test-helpers/with-instrumentation)"
  [f]
  (instrument-all)
  (try
    (f)
    (finally
      (unstrument-all))))

;; -----------------------------------------------------------------------------
;; Loud self-skip for a missing prerequisite (sl-v6x3)
;;
;; A cold `git clone` of the public tree ships neither the Cucumber corpus
;; (a gitignored cucumber/gherkin clone) nor a built jar. The tests that need
;; one must never run red for a missing prerequisite — and never pass
;; silently either. Kaocha has a runtime pending event: reporting
;; `{:type :kaocha/pending}` from a test body prints a yellow P, counts as
;; "N pending" in the summary line and lists the test under PENDING. Kaocha
;; does not render the event's :message and its output capture swallows a
;; plain println, so the reason (naming the one fetch command) is printed
;; through clojure.test's *test-out*, which the capture plugin leaves alone.
;; -----------------------------------------------------------------------------

(defn skip-pending!
  "Record a VISIBLE kaocha skip: one `SKIP <reason>` line on the test
   output stream plus a :kaocha/pending event (counted and listed by kaocha;
   under plain clojure.test the event falls to the default reporter). Never a
   passing no-op — a skipped test shows up in the summary as pending. The
   event carries the skipping test's own file:line (kaocha would otherwise
   cite this helper's), so the PENDING line points at the test."
  [reason]
  (let [{:keys [file line]} (some-> t/*testing-vars* first meta)]
    (t/with-test-out
      (println (str "\nSKIP " reason))
      (flush))
    (t/do-report (cond-> {:type :kaocha/pending :message reason}
                   file (assoc :file file)
                   line (assoc :line line)))))

(def corpus-prerequisite
  "The official Cucumber compliance corpus, cloned by `bin/compliance` into
   compliance/gherkin (the compliance suite and the fuzz :corpus source both
   read compliance/gherkin/testdata). Not shipped in the public tree."
  {:present? #(fs/directory? "compliance/gherkin/testdata")
   :reason (str "Cucumber compliance corpus absent at compliance/gherkin/testdata "
                "— fetch it with bin/compliance")})

(def jar-prerequisite
  "A built jar next to bin/sl. Mirrors bin/sl's flat discovery: the first
   regular file matching bin/shiftlefter*.jar (the dev tree links
   bin/shiftlefter.jar; a release zip ships shiftlefter-vX.Y.Z.jar)."
  {:present? #(some fs/regular-file? (fs/glob "bin" "shiftlefter*.jar"))
   :reason (str "no built jar next to bin/sl (bin/shiftlefter*.jar) "
                "— build it with clojure -T:build uberjar")})

(defn with-prerequisite
  "Run `body-thunk` when the prerequisite is present; otherwise record a
   visible pending skip naming the fetch (`skip-pending!`)."
  [{:keys [present? reason]} body-thunk]
  (if (present?)
    (body-thunk)
    (skip-pending! reason)))

;; -----------------------------------------------------------------------------
;; Process-wide state, emptied before every test namespace (sl-node)
;;
;; A run under test (`execute!` and friends) loads the project's step files
;; into the process-wide step registry and its intents into the intent cache,
;; and leaves them there: that is the product's behaviour (the next run clears
;; before it loads). So every test namespace that runs a project leaves
;; something behind, and a later namespace that reads either store directly
;; saw whatever the shuffle put before it. The kaocha hook below empties both
;; stores when a test namespace is entered, so every namespace starts from
;; the same state, nothing, whatever ran first. A namespace that wants the
;; built-in steps reloads them itself (`(require … :reload)`), as the runner
;; does at every invocation.
;; -----------------------------------------------------------------------------

(defonce ^{:doc "The ids of the test namespaces the hook has emptied the stores
   for, in this process. Read by the test that the hook is live."}
  emptied-for
  (atom #{}))

(defn empty-global-state!
  "Empty the step registry and the intent cache."
  []
  ((requiring-resolve 'shiftlefter.stepengine.registry/clear-registry!))
  ((requiring-resolve 'shiftlefter.intent.state/clear-intents!))
  nil)

;; -----------------------------------------------------------------------------
;; Kaocha hook entry points
;; -----------------------------------------------------------------------------

(defn pre-test
  "Kaocha pre-test hook: empty the process-wide state on entering a test
   namespace (every suite in tests.edn; the hook is not per suite)."
  [testable _test-plan]
  (when (= :kaocha.type/ns (:kaocha.testable/type testable))
    (empty-global-state!)
    (swap! emptied-for conj (:kaocha.testable/id testable)))
  testable)

;; -----------------------------------------------------------------------------
;; sl-arym: the run deletes the temp dirs and files it created
;; -----------------------------------------------------------------------------
;;
;; Tests make temp dirs and files through babashka.fs at ~185 sites, most of
;; which never deleted them (89 sl-* dirs left per unit run). Rather than
;; touching every site, the run records every path THIS JVM creates through
;; `fs/create-temp-dir` / `fs/create-temp-file` and deletes exactly those at
;; post-run — never a path it did not create (a peer session's dirs in the
;; same $TMPDIR are safe), never following a symlink out of a recorded path,
;; skipping a path that is gone or is no longer what was made.

(defonce ^:private temp-paths (atom []))
(defonce ^:private fs-originals (atom nil))

(defn- record-temp-paths!
  "Wrap the two babashka.fs constructors so each returned path is recorded."
  []
  (when-not @fs-originals
    (let [dir-f @#'fs/create-temp-dir
          file-f @#'fs/create-temp-file]
      (reset! fs-originals {:dir dir-f :file file-f})
      (alter-var-root #'fs/create-temp-dir
                      (constantly (fn [& args] (let [p (apply dir-f args)] (swap! temp-paths conj [:dir p]) p))))
      (alter-var-root #'fs/create-temp-file
                      (constantly (fn [& args] (let [p (apply file-f args)] (swap! temp-paths conj [:file p]) p)))))))

(declare delete-temp-paths)

(defn delete-recorded-temp-paths!
  "Delete every recorded path, newest first; restore the constructors.
   Returns `{:deleted n :skipped n}`. A recorded DIRECTORY is deleted only
   while it is still a real directory (not a symlink, not gone): its tree
   is walked without following links, so nothing outside it is touched. A
   recorded FILE only while it is still a regular file."
  []
  (when-let [{:keys [dir file]} @fs-originals]
    (alter-var-root #'fs/create-temp-dir (constantly dir))
    (alter-var-root #'fs/create-temp-file (constantly file))
    (reset! fs-originals nil))
  (let [result (delete-temp-paths (reverse @temp-paths))]
    (reset! temp-paths [])
    result))

(defn delete-temp-paths
  "The deletion itself, over `[[:dir|:file path] …]` (pure of the run's
   record, so it can be tested): see `delete-recorded-temp-paths!`."
  [paths]
  (let [nofollow {:nofollow-links true}]
    (reduce (fn [acc [kind p]]
                         (try
                           (cond
                             (fs/sym-link? p) (update acc :skipped inc)
                             (and (= :dir kind) (fs/directory? p nofollow))
                             (do (fs/delete-tree p) (update acc :deleted inc))
                             (and (= :file kind) (fs/regular-file? p nofollow))
                             (do (fs/delete p) (update acc :deleted inc))
                             :else (update acc :skipped inc))
                           (catch Exception _ (update acc :skipped inc))))
                       {:deleted 0 :skipped 0}
                       paths)))

(defn pre-run
  "Kaocha pre-run hook - instruments before test suite."
  [test-plan]
  (record-temp-paths!)
  (let [instrumented (instrument-all)]
    (binding [*out* *err*]
      (println "[spec] Instrumented:" (count instrumented) "functions")
      (flush)))
  test-plan)

(defn post-run
  "Kaocha post-run hook - unstruments after test suite."
  [result]
  (unstrument-all)
  (let [{:keys [deleted skipped]} (delete-recorded-temp-paths!)]
    (binding [*out* *err*]
      (println "[spec] Unstrumented.")
      (println (str "[temp] deleted " deleted " temp path(s) this run created; skipped " skipped))
      (flush)))
  result)
