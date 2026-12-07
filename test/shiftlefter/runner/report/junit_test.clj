(ns shiftlefter.runner.report.junit-test
  "Unit tests for the JUnit-XML reporter (sl-40to).

   Correctness is netted three ways per the grooming: a community XSD
   (test/fixtures/junit/junit.xsd), a parse-back property (clojure.xml,
   zero deps — proves attribute- and text-context escaping), and — outside
   this file — a real GitLab ingest. The macro golden is the standing
   provenance regression the 0.6 macro rewrite must keep green (AC6)."
  (:require [babashka.fs :as fs]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [clojure.xml :as xml]
            [shiftlefter.gherkin.api :as api]
            [shiftlefter.gherkin.pickler :as pk]
            [shiftlefter.stepengine.macros :as macros]
            [shiftlefter.runner.reporter :as reporter]
            [shiftlefter.runner.report.junit :as ju]))

;; -----------------------------------------------------------------------------
;; Fixtures / helpers
;; -----------------------------------------------------------------------------

(def ^:private esc (str (char 0x1b)))   ; ANSI escape introducer
(def ^:private bel (str (char 0x07)))   ; illegal C0 control
(def ^:private nul (str (char 0x00)))   ; illegal C0 control

(def ^:private run-ctx
  {:project-name "demo" :version "0.5.1"
   :started-at "2026-07-09T03:00:00" :hostname "testhost"
   :project-root "/proj" :allow-pending? false})

(defn- step
  ([kw text status] (step kw text status nil))
  ([kw text status error]
   (cond-> {:step {:step/keyword kw :step/text text} :status status :duration-ms 1.0}
     error (assoc :error error))))

(defn- scenario
  "Build a scrubbed scenario envelope (through the REAL scenario-envelope seam)."
  [{:keys [name feature status steps line]}]
  (reporter/scenario-envelope
   {:status status
    :duration-ms 2.0
    :plan {:plan/pickle {:pickle/id (java.util.UUID/randomUUID)
                         :pickle/name name
                         :pickle/feature-name feature
                         :pickle/source-file "/proj/features/x.feature"
                         :pickle/location {:line (or line 1)}}}
    :steps steps}))

(defn- doc [scenarios] (ju/build-document scenarios run-ctx))

(defn- xsd-valid?
  "Validate an XML string against the bundled community JUnit XSD. Throws
   (SAXException) with a descriptive message on invalid input."
  [xml-str]
  (let [factory (javax.xml.validation.SchemaFactory/newInstance
                 javax.xml.XMLConstants/W3C_XML_SCHEMA_NS_URI)
        schema (.newSchema factory (io/file "test/fixtures/junit/junit.xsd"))
        validator (.newValidator schema)]
    (.validate validator
               (javax.xml.transform.stream.StreamSource.
                (java.io.StringReader. xml-str)))
    true))

(defn- parse [xml-str]
  (xml/parse (java.io.ByteArrayInputStream. (.getBytes ^String xml-str "UTF-8"))))

(defn- exc [msg cls] {:type :step/exception :message msg :exception-class cls})

(defn- red-count
  "Number of <failure>+<error> elements in the document."
  [xml]
  (count (re-seq #"<(failure|error)\b" xml)))

;; -----------------------------------------------------------------------------
;; XSD validation + parse-back
;; -----------------------------------------------------------------------------

(deftest crash-marker-suite
  ;; sl-8orx: the crash record renders as ONE synthetic suite with ONE error
  ;; testcase, counted in the root totals — so a crashed invocation's file
  ;; is red beside exit 3 (red iff nonzero). nil is byte-identical.
  (let [scs [(scenario {:name "A" :feature "F" :status :passed
                        :steps [(step "Given" "x" :passed)]})]
        crash {:exception-class "clojure.lang.ExceptionInfo"
               :message "kaboom <b> & \"quoted\""
               :run-id "run-123"}
        xml (ju/build-document scs run-ctx nil crash)
        root (parse xml)
        suites (filter #(= :testsuite (:tag %)) (:content root))
        marker (last suites)]
    (is (xsd-valid? xml) "the marker suite is schema-valid")
    (is (= "2" (get-in root [:attrs :tests])) "root counts the marker as a test")
    (is (= "1" (get-in root [:attrs :errors])) "…and as an error")
    (is (= "0" (get-in root [:attrs :failures])))
    (is (= 2 (count suites)) "the feature suite, then the marker suite LAST")
    (is (= ju/crash-suite-name (get-in marker [:attrs :name])))
    (is (= "1" (get-in marker [:attrs :errors])))
    (is (= "testhost" (get-in marker [:attrs :hostname])) "run-ctx stamps ride it")
    (let [testcase (first (filter #(= :testcase (:tag %)) (:content marker)))
          error (first (filter #(= :error (:tag %)) (:content testcase)))]
      (is (= "runner crash" (get-in testcase [:attrs :name])))
      (is (= "crash" (get-in error [:attrs :type])))
      (is (str/starts-with? (get-in error [:attrs :message])
                            "Runner crash: clojure.lang.ExceptionInfo: kaboom")
          "the message is escaped for the attribute context and parses back")
      (let [body (apply str (:content error))]
        (is (str/includes? body "exception-class: clojure.lang.ExceptionInfo"))
        (is (str/includes? body "message: kaboom <b>"))
        (is (str/includes? body "run-id: run-123") "the three fields the HTML :crash record carries too")))
    (is (= (ju/build-document scs run-ctx) (ju/build-document scs run-ctx nil nil))
        "no crash = today's document, byte for byte")
    (is (= 1 (red-count (ju/build-document scs run-ctx nil crash)))
        "exactly one red element is the marker's")
    (testing "sl-n6io: a record carrying :scenario adds ONE body line — name and
              project-relative file:line, like the testcase file attribute"
      (let [with-scenario (assoc crash :scenario {:name "KABOOM marker scenario"
                                                  :source-file "/proj/features/escape.feature"
                                                  :line 5})
            ctx (assoc run-ctx :project-root "/proj")
            plain (ju/build-document scs ctx nil crash)
            named (ju/build-document scs ctx nil with-scenario)
            added (remove (set (str/split-lines plain)) (str/split-lines named))]
        (is (xsd-valid? named) "still schema-valid")
        (is (= ["scenario: KABOOM marker scenario (features/escape.feature:5)"] added)
            "exactly one line differs, and it is the scenario line")
        (is (= (str/replace named "scenario: KABOOM marker scenario (features/escape.feature:5)\n" "")
               plain)
            "remove that line and the two documents are byte-identical — the no-scenario body is untouched")
        (is (not (str/includes? plain "scenario:"))
            "a crash with no scenario to name prints no scenario line")))))

(deftest validates-against-community-xsd
  (testing "AC2: a mixed pass/fail/error/skipped document validates"
    (let [xml (doc [(scenario {:name "p" :feature "F" :status :passed
                               :steps [(step "Given" "a" :passed)]})
                    (scenario {:name "f" :feature "F" :status :failed
                               :steps [(step "Then" "b" :failed {:type :step/invalid-return :message "bad"})]})
                    (scenario {:name "e" :feature "F" :status :failed
                               :steps [(step "Then" "c" :failed (exc "boom" "java.lang.RuntimeException"))]})
                    (scenario {:name "s" :feature "F" :status :skipped
                               :steps [(step "Given" "d" :skipped)]})])]
      (is (true? (xsd-valid? xml))))))

(deftest parse-back-round-trips
  (testing "AC7: output re-parses (attribute- and text-context escaping hold)"
    (let [xml (doc [(scenario {:name "has <angle> & \"quote\"" :feature "F & <G>"
                               :status :failed
                               :steps [(step "Then" "x > y & z" :failed (exc "a < b & \"c\"" "E"))]})])
          tree (parse xml)]
      (is (= :testsuites (:tag tree)))
      ;; the raw special chars survive as decoded text after parse-back
      (let [tc (->> (tree-seq map? :content tree)
                    (filter #(= :testcase (:tag %))) first)]
        (is (= "has <angle> & \"quote\"" (get-in tc [:attrs :name])))))))

;; -----------------------------------------------------------------------------
;; RED <=> NONZERO (AC3) across all statuses, both allow-pending? modes
;; -----------------------------------------------------------------------------

(deftest red-iff-nonzero
  (testing "pass => 0 red"
    (is (zero? (red-count (doc [(scenario {:name "p" :feature "F" :status :passed
                                           :steps [(step "Given" "a" :passed)]})])))))
  (testing "fail (invalid-return, no exception-class) => >=1 red (<failure>)"
    (let [xml (doc [(scenario {:name "f" :feature "F" :status :failed
                               :steps [(step "Then" "b" :failed {:type :step/invalid-return :message "bad"})]})])]
      (is (pos? (red-count xml)))
      (is (str/includes? xml "<failure"))))
  (testing "thrown step (has exception-class) => >=1 red — a <failure> typed by the
            exception class (sl-54jn: a :failed scenario is exit 1, so <failure>;
            <error> is the scenario-:error arm, exit 4)"
    (let [xml (doc [(scenario {:name "e" :feature "F" :status :failed
                               :steps [(step "Then" "c" :failed (exc "boom" "java.lang.RuntimeException"))]})])]
      (is (pos? (red-count xml)))
      (is (str/includes? xml "<failure type=\"java.lang.RuntimeException\""))
      (is (not (str/includes? xml "<error")))))
  (testing "D2: pending is RED under strict (exit 1) — <failure type='pending'>"
    (let [xml (ju/build-document
               [(scenario {:name "pn" :feature "F" :status :pending
                           :steps [(step "When" "wait" :pending)]})]
               (assoc run-ctx :allow-pending? false))]
      (is (pos? (red-count xml)))
      (is (str/includes? xml "type=\"pending\""))))
  (testing "D2: pending is GREEN under allow-pending? (exit 0) — <skipped>"
    (let [xml (ju/build-document
               [(scenario {:name "pn" :feature "F" :status :pending
                           :steps [(step "When" "wait" :pending)]})]
               (assoc run-ctx :allow-pending? true))]
      (is (zero? (red-count xml)))
      (is (str/includes? xml "<skipped"))
      (is (true? (xsd-valid? xml))))))

;; -----------------------------------------------------------------------------
;; testcase identity (AC4)
;; -----------------------------------------------------------------------------

(deftest testcase-identity-stable
  (let [xml (doc [(scenario {:name "Login works" :feature "Auth" :status :passed :line 7
                             :steps [(step "Given" "a" :passed)]})])]
    (testing "name / classname / file / line present"
      (is (str/includes? xml "name=\"Login works\""))
      (is (str/includes? xml "classname=\"Auth\""))
      (is (str/includes? xml "file=\"features/x.feature\""))
      (is (str/includes? xml "line=\"7\"")))
    (testing "no :pickle/id UUID leaks into the document"
      (is (not (re-find #"[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}" xml))))))

(deftest identical-outline-row-names-disambiguated
  (testing "AC4: identical names within a feature get stable ' (example N)'"
    (let [xml (doc [(scenario {:name "Row" :feature "F" :status :passed :steps [(step "Given" "a" :passed)]})
                    (scenario {:name "Row" :feature "F" :status :passed :steps [(step "Given" "a" :passed)]})
                    (scenario {:name "Unique" :feature "F" :status :passed :steps [(step "Given" "a" :passed)]})])]
      (is (str/includes? xml "name=\"Row (example 1)\""))
      (is (str/includes? xml "name=\"Row (example 2)\""))
      ;; the unique name is left alone
      (is (str/includes? xml "name=\"Unique\""))
      (is (not (str/includes? xml "name=\"Unique (example"))))))

;; -----------------------------------------------------------------------------
;; Sanitization (AC7) — control chars built via `char` to keep the source clean
;; -----------------------------------------------------------------------------

(deftest sanitization
  (testing "ANSI escapes stripped from messages and transcripts"
    (is (= "red" (ju/clean (str esc "[31m" "red" esc "[0m")))))
  (testing "XML-1.0-illegal control chars (BEL, NUL) replaced with U+FFFD; tab/LF/CR kept"
    (is (= "a\uFFFD\uFFFDb" (ju/clean (str "a" bel nul "b"))))
    (is (= "a\tb\nc\r" (ju/clean "a\tb\nc\r"))))
  (testing "]]> inside system-out is split so it cannot close CDATA early"
    (let [xml (doc [(scenario {:name "cd" :feature "F" :status :passed
                               :steps [(step "Given" "danger ]]> here" :passed)]})])]
      (is (not (str/includes? (subs xml (str/index-of xml "<system-out>")) "danger ]]> here")))
      (is (str/includes? xml "]]]]><![CDATA[>"))
      (is (true? (xsd-valid? xml)))))
  (testing "control chars in step text don't break the document"
    (let [xml (doc [(scenario {:name "ctl" :feature "F" :status :passed
                               :steps [(step "Given" (str "bell" bel "null" nul " ok") :passed)]})])]
      (is (true? (xsd-valid? xml)))
      (is (= :testsuites (:tag (parse xml))))))
  (testing "UTF-8 declared"
    (is (str/includes? (doc [(scenario {:name "u" :feature "F" :status :passed
                                        :steps [(step "Given" "a" :passed)]})])
                       "encoding=\"UTF-8\""))))

;; -----------------------------------------------------------------------------
;; edn-safe accumulator (AC10)
;; -----------------------------------------------------------------------------

(deftest envelopes-stay-edn-safe
  (testing "the scenario envelopes the reporter accumulates round-trip as EDN"
    (let [envs [(scenario {:name "p" :feature "F" :status :passed
                           :steps [(step "Given" "a" :passed)]})
                (scenario {:name "e" :feature "F" :status :failed
                           :steps [(step "Then" "c" :failed (exc "boom" "E"))]})]]
      (is (every? reporter/edn-safe? envs)))))

;; -----------------------------------------------------------------------------
;; Loud failure on write error (AC8, reporter invariant 4)
;; -----------------------------------------------------------------------------

(deftest write-failure-throws
  (testing "AC8: a file-write failure at run-end throws, not swallows"
    ;; A path whose parent is an existing FILE cannot be mkdir'd or written —
    ;; spit throws, and on-run-end must let it propagate.
    (let [tmp (doto (java.io.File/createTempFile "sl-junit" ".notdir") (.deleteOnExit))
          bad-path (str (.getPath tmp) "/report.xml")
          r (ju/make-reporter {:path bad-path})]
      (reporter/on-run-start r run-ctx)
      (reporter/on-scenario-complete
       r (scenario {:name "p" :feature "F" :status :passed
                    :steps [(step "Given" "a" :passed)]}))
      (is (thrown? java.io.IOException (reporter/on-run-end r nil)))
      (.delete tmp))))

;; -----------------------------------------------------------------------------
;; MACRO GOLDEN (AC6) — provenance guard for the 0.6 macro rewrite
;; -----------------------------------------------------------------------------

(defn- macro-scenario
  "Build a scrubbed scenario envelope from REAL macro expansion of
   macro_happy.feature (via expand-pickle against auth.ini), assigning
   deterministic statuses with a failing expanded child at index 3. The
   provenance keys (:step/synthetic?, :step/macro role/key/index/call-site/
   step-count) come from the real expander — that is what this golden locks."
  []
  (let [src (slurp "test/fixtures/features/macro_happy.feature")
        {:keys [ast]} (api/parse-string src)
        ;; registry arg is unused by pickles but its fdef requires a map
        {:keys [pickles]} (pk/pickles ast {} "test/fixtures/features/macro_happy.feature")
        {:keys [registry]} (macros/load-registries ["test/fixtures/macros/auth.ini"])
        {:keys [pickle]} (macros/expand-pickle {:enabled? true} (first pickles) registry)
        steps (:pickle/steps pickle)
        ;; wrapper(rolled :failed), 5 children [pass pass FAIL skip skip], trailing skip
        statuses [:failed :passed :passed :failed :skipped :skipped :skipped]
        errs {3 (exc "button missing" "clojure.lang.ExceptionInfo")}
        srs (map-indexed (fn [i s]
                           (cond-> {:step s :status (nth statuses i) :duration-ms (double i)}
                             (errs i) (assoc :error (errs i))))
                         steps)]
    (reporter/scenario-envelope
     {:status :failed :duration-ms 12.0
      :plan {:plan/pickle pickle} :steps (vec srs)})))

(def ^:private macro-golden-file "test/fixtures/junit/macro-golden.xml")

(deftest macro-golden
  (let [xml (ju/build-document [(macro-scenario)]
                               (assoc run-ctx :project-root
                                      (System/getProperty "user.dir")))]
    (testing "authored-primary wrapper is a transcript line, NOT its own testcase"
      (is (= 1 (count (re-seq #"<testcase\b" xml))) "one testcase per scenario, macro-proof")
      (is (str/includes? xml "Given login as alice + [failed]")))
    (testing "each expanded child carries a '+ [key N/5]' marker"
      (doseq [n (range 1 6)]
        (is (str/includes? xml (str "+ [login as alice " n "/5]")))))
    (testing "child failure attributes BOTH call-site (key + feature line) AND child (index, text)"
      ;; apostrophes are literal inside double-quoted attributes (no &apos;)
      (is (str/includes? xml "via macro 'login as alice' called at feature line 3, step 3/5"))
      (is (str/includes? xml "I enter password")))
    (testing "wrapper-status quirk: the synthetic wrapper rolls up to its children's
              worst status and is EXCLUDED from being a testcase; the real failing
              leaf (not the wrapper) is what <failure> names (sl-54jn: a thrown
              step is exit-1 territory, so <failure>)."
      (is (str/includes? xml "<failure"))
      (is (not (str/includes? xml "<error")))
      (is (not (str/includes? xml "message=\"login as alice +\""))))
    (testing "byte-locked golden (regenerate deliberately if the mapping changes)"
      (is (.exists (io/file macro-golden-file))
          "missing macro golden — regenerate with the ns comment recipe")
      (is (= (slurp macro-golden-file) xml)
          "macro XML drifted — if intentional, regenerate the golden and say so"))
    (testing "the golden validates against the XSD"
      (is (true? (xsd-valid? xml))))))

;; -----------------------------------------------------------------------------
;; :error status — scenario-level hook failures (sl-esq)
;; -----------------------------------------------------------------------------

(defn- error-scenario
  "An :error scenario (hook threw) built through the REAL envelope seam —
   the :error lives on the scenario, all steps :skipped."
  []
  (reporter/scenario-envelope
   {:status :error
    :duration-ms 2.0
    :error {:type :hook/before-failed
            :message "connection refused"
            :hook "reset-db"
            :registration {:path "/proj/hooks.clj"}
            :tag-source {:file "/proj/features/x.feature" :line 3}}
    :plan {:plan/pickle {:pickle/id (java.util.UUID/randomUUID)
                         :pickle/name "Seeded scenario"
                         :pickle/feature-name "Seeding"
                         :pickle/source-file "/proj/features/x.feature"
                         :pickle/location {:line 3}}}
    :steps [(step "Given" "I log in" :skipped)]}))

(deftest error-scenario-renders-error-element-with-hook-type
  (let [xml (doc [(error-scenario)])]
    (testing "renders <error> with a hook-typed type attribute — never <skipped>"
      (is (str/includes? xml "<error type=\"hook/before-failed\""))
      (is (not (str/includes? xml "scenario not executed"))))
    (testing "message carries hook name + dual attribution"
      (is (str/includes? xml "hook 'reset-db' -- connection refused"))
      (is (str/includes? xml "[registered at /proj/hooks.clj]"))
      (is (str/includes? xml "[tagged at /proj/features/x.feature:3]")))
    (testing "testsuite rollup counts it under errors"
      (is (str/includes? xml "errors=\"1\"")))
    (testing "still XSD-valid"
      (is (true? (xsd-valid? xml))))))

(deftest hook-lines-render-in-system-out
  (let [env (reporter/scenario-envelope
             {:status :passed
              :duration-ms 2.0
              :plan {:plan/pickle {:pickle/id (java.util.UUID/randomUUID)
                                   :pickle/name "Hooked"
                                   :pickle/feature-name "Hooks"
                                   :pickle/source-file "/proj/features/h.feature"
                                   :pickle/location {:line 1}}}
              :steps [(step "Given" "a step" :passed)]
              :hooks [{:name "reset-db" :phase :before :status :ok
                       :duration-ms 1.5 :contributed [:seed/user-id]}
                      {:name "screenshot" :phase :after :status :ok
                       :duration-ms 0.5}]})
        xml (doc [env])]
    (testing "before-phase above the steps, after-phase below"
      (let [cdata xml
            before-idx (str/index-of cdata "hook reset-db [before] [ok]")
            step-idx (str/index-of cdata "Given a step [passed]")
            after-idx (str/index-of cdata "hook screenshot [after] [ok]")]
        (is (and before-idx step-idx after-idx))
        (is (< before-idx step-idx after-idx))))
    (testing ":contributed keys ride the before line"
      (is (str/includes? xml "-> :seed/user-id")))
    (testing "still XSD-valid"
      (is (true? (xsd-valid? xml))))))

(deftest attachment-lines-render-in-system-out
  ;; sl-l9nj: healthy refs use the Jenkins JUnit-Attachments convention with
  ;; absolute paths (relative refs absolutized against run-ctx
  ;; :artifacts-root); errored refs get a plain FAILED line — never an
  ;; [[ATTACHMENT]] pointer at a file that isn't there.
  (let [env (reporter/scenario-envelope
             {:status :passed
              :duration-ms 2.0
              :plan {:plan/pickle {:pickle/id (java.util.UUID/randomUUID)
                                   :pickle/name "Evidenced"
                                   :pickle/feature-name "Attach"
                                   :pickle/source-file "/proj/features/a.feature"
                                   :pickle/location {:line 1}}}
              :steps [(step "Given" "a step" :passed)]
              :hooks [{:name "shot" :phase :after :status :ok :duration-ms 0.5}]
              :attachments [#:attachment{:kind :screenshot
                                         :path "attachments/evidenced/s.png"
                                         :source [:hook "shot"]}
                            #:attachment{:kind :page-source
                                         :path "/elsewhere/dump.html"}
                            #:attachment{:kind :console
                                         :path "attachments/evidenced/c.log"
                                         :error "console read timed out"}]})
        xml (ju/build-document [env] (assoc run-ctx :artifacts-root "/results/run"))]
    (testing "relative refs absolutized against :artifacts-root"
      (is (str/includes? xml "[[ATTACHMENT|/results/run/attachments/evidenced/s.png]]")))
    (testing "absolute refs verbatim"
      (is (str/includes? xml "[[ATTACHMENT|/elsewhere/dump.html]]")))
    (testing "errored refs are FAILED lines, never pointers"
      (is (str/includes? xml "attachment console FAILED: console read timed out"))
      (is (not (str/includes? xml "[[ATTACHMENT|attachments/evidenced/c.log")))
      (is (not (str/includes? xml "[[ATTACHMENT|/results/run/attachments/evidenced/c.log"))))
    (testing "attachment lines land after the after-phase hook lines"
      (let [hook-idx (str/index-of xml "hook shot [after] [ok]")
            att-idx (str/index-of xml "[[ATTACHMENT|/results/run")]
        (is (and hook-idx att-idx))
        (is (< hook-idx att-idx))))
    (testing "still XSD-valid"
      (is (true? (xsd-valid? xml))))))

;; -----------------------------------------------------------------------------
;; The derived-denials suite (sl-beaw, S24)
;; -----------------------------------------------------------------------------

(def ^:private matrix-bounds
  {:regions-no-door ["Nav"] :components-no-door [] :unmeasured ["Reports"] :no-allowed-type []
   :address-only [] :underivable-no-instance [] :unprovisionable [:bot] :no-proving-page []
   :interfaces [:web]
   :interface-sentence "web UI route guards and element presence probed; the API is not"
   :object-sentence "object level: NOT tested" :circumstance nil
   :flash-sentence "The matrix does not check for flashes: a page seen before its refusal is recorded when it is seen, and seeing none proves nothing; flash checks belong in explicit regression tests."
   :scope "Page and control level. It shows what the page offers each user, not what the server would do if asked. It does not yet test whether one user can reach another user's data, and it does not test the API."})

(defn- mx-check [kind name subject expected seen verdict & {:as more}]
  (merge (cond-> {:check kind :subject subject :interface :web :expected expected
                  :expected-from :allowed :expected-at 3 :seen seen :verdict verdict}
           (contains? #{:allowed :denial} kind) (assoc :page name :door "/x")
           (contains? #{:shown :refusal} kind) (assoc :control name :on-page "Login"))
         more))

(def ^:private let-in {:outcome :named :answer :let-in :grade :landmark :first-seen-ms 0 :settled-ms 500})
(def ^:private refused {:outcome :named :answer :denied/redirect :first-seen-ms 0 :settled-ms 500})
(def ^:private absent {:outcome :named :answer :absent :on-page "Login" :visible-after-ms nil :window-ms 500})

(defn- matrix-record [sessions checks result]
  {:status :ran :group "app" :bounds matrix-bounds
   :timing {:web {:deadline-ms 3000 :interval-ms 100 :settle-ms 500 :quiet-ms 5000 :sources {}}}
   :sessions sessions :pages [] :controls [] :checks checks :summary {}
   :result (merge {:exit-code 0 :failures {}} result) :warnings [] :errors []})

(def ^:private green-matrix
  (matrix-record
   [{:subject :guest :interface :web :status :provisioned :login {:kind :anonymous :ms 100}}
    {:subject :admin :interface :web :status :provisioned :login {:kind :macro :recipe "admin logs in" :ms 900}}
    {:subject :bot :interface nil :status :unprovisionable :unprovisionable {:kind :no-session}}]
   [(mx-check :denial "Admin" :guest :denied/redirect refused :match)
    (mx-check :refusal "Nav.admin-link" :guest :denied/absent absent :match :corroborated {:by [:admin]})
    (mx-check :refusal "Nav.other" :guest :denied/absent absent :match :not-corroborated {:reason :nobody-shown})
    (mx-check :allowed "Admin" :admin :allowed let-in :match :proves :first)
    (mx-check :allowed "Admin" :admin :allowed let-in :match :proves :last :revisit true)
    (mx-check :denial "Login" :admin :denied/cancelled refused :match :vacuous :session-lost)
    (mx-check :refusal "Nav.admin-link" :bot :denied/absent
              {:outcome :not-reached :reason :refused :on-page "Login" :refusal :denied/redirect
               :text "not reached: refused at Login (:denied/redirect)"} :not-reached)]
   {}))

(defn- suite-of [xml]
  (->> (tree-seq map? :content (parse xml))
       (filter #(and (= :testsuite (:tag %)) (= "derived denials" (get-in % [:attrs :name]))))
       first))

(deftest the-matrix-suite-is-one-case-per-session-and-per-check
  (let [xml (ju/build-document [(scenario {:name "p" :feature "F" :status :passed :steps [(step "Given" "a" :passed)]})]
                               run-ctx nil nil green-matrix)
        suite (suite-of xml)
        cases (filter #(= :testcase (:tag %)) (:content suite))]
    (testing "validates and parses back with the suite in it"
      (is (true? (xsd-valid? xml)))
      (is (some? suite)))
    (testing "the properties: version, status, group, every bounds line, the timing (R8)"
      (let [props (->> (tree-seq map? :content suite) (filter #(= :property (:tag %))) (map (comp (juxt :name :value) :attrs)) (into {}))]
        (is (= "0.5.1" (props "shiftlefter.version")))
        (is (= "ran" (props "denials.status")))
        (is (= "app" (props "denials.group")))
        (is (= "Reports" (props "denials.bounds.unmeasured")))
        (is (= "bot" (props "denials.bounds.unprovisionable")))
        (is (= "object level: NOT tested" (props "denials.bounds.object")))
        (is (= (:flash-sentence matrix-bounds) (props "denials.bounds.flashes")) "sl-3z0k: the matrix does not check for flashes")
        (is (= (:scope matrix-bounds) (props "denials.bounds.scope")) "the scope line (S25), verbatim")
        (is (= "500" (props "denials.timing.web.settle-ms")))
        (is (= "5000" (props "denials.timing.web.quiet-ms")) "sl-20ek: the quiet period rides the suite")))
    (testing "names: login · type, then page · type / control · type, the revisit marked"
      (is (= ["login · guest" "login · admin" "login · bot"
              "Admin · guest" "Nav.admin-link · guest" "Nav.other · guest" "Admin · admin" "Admin · admin · again"
              "Login · admin" "Nav.admin-link · bot"]
             (mapv #(get-in % [:attrs :name]) cases)))
      (is (every? #(= "derived denials" (get-in % [:attrs :classname])) cases)))
    (testing "outcomes: pass, skipped for vacuous / not reached / not corroborated / unprovisionable (S24)"
      (is (= "4" (get-in suite [:attrs :skipped])) "the vacuous match, the not-reached control, the uncorroborated absence, the bot's login")
      (is (str/includes? xml "<skipped message=\"vacuous: session lost during the run — refused :denied/redirect at 0.0 s, settled 0.5 s → match · VACUOUS (session lost during the run)\"/>"))
      (is (str/includes? xml "<skipped message=\"absent, not corroborated: no user was shown Nav.other — absent (on Login, watched 0.5 s after settle) → match (not corroborated)\"/>"))
      (is (str/includes? xml "<skipped message=\"not reached: refused at Login (:denied/redirect) → not reached\"/>"))
      (is (str/includes? xml "<skipped message=\"unprovisionable (no login declared)\"/>"))
      (is (zero? (red-count xml)) "exit 0: nothing red"))
    (testing "the root totals count the suite"
      (is (= "11" (get-in (parse xml) [:attrs :tests])) "one scenario + ten matrix cases"))))

(deftest the-matrix-suite-is-red-iff-the-matrix-exit-is-nonzero
  (let [doc (fn [m] (ju/build-document [] run-ctx nil nil m))]
    (testing "a failing verdict is a <failure> typed by the verdict, the console's line as its message"
      (let [xml (doc (matrix-record [] [(mx-check :denial "Admin" :guest :denied/redirect let-in :escalation)
                                        (mx-check :allowed "Admin" :admin :allowed refused :broken-entitlement :caveat :never-seen-logged-in)]
                                    {:exit-code 1}))]
        (is (str/includes? xml "<failure type=\"escalation\" message=\"let in (landmark) at 0.0 s, settled 0.5 s → ESCALATION\"/>"))
        (is (str/includes? xml "<failure type=\"broken-entitlement\" message=\"refused :denied/redirect at 0.0 s, settled 0.5 s → BROKEN ENTITLEMENT (never seen logged in)\"/>"))
        (is (= 2 (red-count xml)))
        (is (true? (xsd-valid? xml)))))
    (testing "a login the app never answered is <error type=\"unobserved\"> — exit 4 (sl-c809 pin P2)"
      (let [xml (doc (matrix-record [{:subject :admin :interface :web :status :unprovisioned
                                      :unprovisioned {:kind :macro :recipe "admin logs in" :step ":admin opens the browser to Login"
                                                      :error "SUT unreachable: ERR_CONNECTION_REFUSED for http://h/login" :class :observation}}]
                                    [] {:exit-code 4}))]
        (is (str/includes? xml "<error type=\"unobserved\" message=\"UNOBSERVED (the app never answered the login; degrades the run, exit 4): &quot;admin logs in&quot; failed at"))
        (is (not (str/includes? xml "<failure")))
        (is (true? (xsd-valid? xml)))))
    (testing "a failed login is a <failure type=\"unprovisioned\"> — exit 1 with no check at all stays red (J1)"
      (let [xml (doc (matrix-record [{:subject :admin :interface :web :status :unprovisioned
                                      :unprovisioned {:kind :macro :recipe "admin logs in" :step ":admin clicks Login.submit" :error "boom"}}]
                                    [] {:exit-code 1}))]
        (is (str/includes? xml "<failure type=\"unprovisioned\" message=\"UNPROVISIONED (fails the run): &quot;admin logs in&quot; failed at &quot;:admin clicks Login.submit&quot; — boom\"/>"))
        (is (= 1 (red-count xml)))))
    (testing "unobserved and aborted are <error> — exit 4"
      (let [xml (doc (matrix-record [{:subject :guest :interface :web :status :aborted
                                      :aborted {:error "fell over" :class "clojure.lang.ExceptionInfo" :at {:page "Admin" :subject :guest}
                                                :frames [{:class "shiftlefter.denials.executor$visit_page_BANG_" :method "invoke" :line 90}]}}]
                                    [(mx-check :denial "Admin" :guest :denied/redirect {:outcome :unobserved :error "connection refused"} :unobserved)]
                                    {:exit-code 4}))]
        (is (str/includes? xml "<error type=\"aborted\" message=\"ABORTED (degrades the run, exit 4): clojure.lang.ExceptionInfo: fell over — at Admin · guest — in shiftlefter.denials.executor$visit_page_BANG_.invoke (line 90)\"/>")
            "R1: the first ShiftLefter frame beside the message")
        (is (str/includes? xml "<error type=\"unobserved\" message=\"UNOBSERVED: connection refused → UNOBSERVED\"/>"))
        (is (= 2 (red-count xml)))
        (is (true? (xsd-valid? xml)))))))

(deftest a-skipped-or-not-run-matrix-is-a-suite-with-one-skipped-case
  ;; Tower's pin P2: a build page that shows nothing cannot be told from a
  ;; project with no expectations file; one skipped case can.
  (doseq [[m expected-msg] [[{:status :skipped :group "app" :reason :filter :text "matrix skipped by filter (--skip-denials)"}
                             "matrix skipped by filter (--skip-denials)"]
                            [{:status :not-run :group "app" :reason :group-did-not-run
                              :text "setup group \"app\" did not run — nothing demonstrated, nothing counted"}
                             ;; sl-gv9l (a): a not-run record says the matrix never ran
                             "derived denials not run: setup group \"app\" did not run — nothing demonstrated, nothing counted"]]]
    (let [xml (ju/build-document [] run-ctx nil nil m)
          suite (suite-of xml)]
      (is (true? (xsd-valid? xml)))
      (is (= {:tests "1" :failures "0" :errors "0" :skipped "1"} (select-keys (:attrs suite) [:tests :failures :errors :skipped])))
      (is (= expected-msg (-> (tree-seq map? :content suite) (->> (filter #(= :skipped (:tag %)))) first :attrs :message)))
      (is (str/includes? xml (str "<property name=\"denials.reason\" value=\"" (name (:reason m)) "\"/>")))
      (is (not (str/includes? xml "denials.bounds")) "no plan half, no bounds properties")))
  (testing "an aborted record is one <error> case"
    (let [xml (ju/build-document [] run-ctx nil nil
                                 {:status :aborted :group "app" :reason :exception :bounds matrix-bounds :timing {}
                                  :sessions [] :pages [] :controls [] :checks [] :summary {} :warnings [] :errors []
                                  :error "boom" :class "java.lang.IllegalStateException" :frames []
                                  :text "the matrix threw before any result was recorded: java.lang.IllegalStateException: boom"})]
      (is (str/includes? xml "<error type=\"aborted\" message=\"the matrix threw before any result was recorded: java.lang.IllegalStateException: boom\"/>"))
      (is (= 1 (red-count xml)))
      (is (true? (xsd-valid? xml))))))

(deftest no-record-no-suite-byte-for-byte
  (let [scs [(scenario {:name "p" :feature "F" :status :passed :steps [(step "Given" "a" :passed)]})]]
    (is (= (ju/build-document scs run-ctx) (ju/build-document scs run-ctx nil nil nil)))
    (is (not (str/includes? (ju/build-document scs run-ctx) "derived denials")))))

;; Regenerate the macro golden (run in a REPL after a deliberate mapping change):
;;   (spit "test/fixtures/junit/macro-golden.xml"
;;         (shiftlefter.runner.report.junit/build-document
;;           [(#'shiftlefter.runner.report.junit-test/macro-scenario)]
;;           (assoc @#'shiftlefter.runner.report.junit-test/run-ctx
;;                  :project-root (System/getProperty "user.dir"))))

;; -----------------------------------------------------------------------------
;; sl-j2c3 (parity rule 4; shape ruled by the Chair 2026-11-18): the run's
;; warnings ride <system-err> on each feature suite
;; -----------------------------------------------------------------------------

(def ^:private lint-diagnostics
  {:config-lints [{:type :config/unknown-key :key :runer
                   :message "unknown top-level config key :runer"
                   :def-site {:file "/proj/sl/shiftlefter.edn"}}]
   :glossary-lints [{:type :glossary/override-flag-ignored
                     :message "Glossary file verbs.edn carries :override-defaults"}]
   :tag-lints [{:type :tag/skip-without-reason :message "@skip needs a reason"}]})

(defn- two-feature-scenarios []
  [(scenario {:name "p" :feature "F" :status :passed
              :steps [(step "Given" "a" :passed)]})
   (assoc-in (scenario {:name "q" :feature "G" :status :passed
                        :steps [(step "Given" "b" :passed)]})
             [:plan :plan/pickle :pickle/source-file] "/proj/features/y.feature")])

(defn- suites [xml-str]
  (filter #(= :testsuite (:tag %)) (:content (parse xml-str))))

(defn- system-err-of [suite]
  (->> (:content suite) (filter #(= :system-err (:tag %))) first :content (apply str)))

(deftest warning-lines-are-the-consoles-stderr-lines
  (is (= ["Config warning: unknown top-level config key :runer [/proj/sl/shiftlefter.edn]"
          "Glossary warning: Glossary file verbs.edn carries :override-defaults"
          "Tag warning: @skip needs a reason"]
         (ju/warning-lines lint-diagnostics)))
  (is (= [] (ju/warning-lines nil)))
  (is (= [] (ju/warning-lines {:undefined [] :errors []}))))

(deftest warnings-ride-system-err-on-each-feature-suite
  (let [scs (two-feature-scenarios)
        lines (ju/warning-lines lint-diagnostics)
        xml (ju/build-document scs (assoc run-ctx :warning-lines lines))]
    (testing "still valid against the community schema: a standard element
              in the schema's place, no extension"
      (is (true? (xsd-valid? xml))))
    (testing "every feature suite carries the same block (JUnit has no
              run-level slot)"
      (let [ss (suites xml)]
        (is (= 2 (count ss)))
        (doseq [suite ss]
          (is (= (str (str/join "\n" lines) "\n") (system-err-of suite)))
          (is (= :system-err (:tag (last (:content suite))))
              "after the testcases"))))
    (testing "no warnings: byte-identical to the document without the key"
      (is (= (ju/build-document scs run-ctx)
             (ju/build-document scs (assoc run-ctx :warning-lines []))))
      (is (not (str/includes? (ju/build-document scs run-ctx) "system-err"))))
    (testing "a warning never changes a count"
      (is (= (re-seq #"(?:tests|failures|errors|skipped)=\"\d+\"" (ju/build-document scs run-ctx))
             (re-seq #"(?:tests|failures|errors|skipped)=\"\d+\"" xml))))
    (testing "the crash suite does not carry the block"
      (let [with-crash (ju/build-document
                        scs (assoc run-ctx :warning-lines lines) nil
                        {:exception-class "java.lang.Error" :message "x" :run-id "r"})
            crash-suite (last (suites with-crash))]
        (is (true? (xsd-valid? with-crash)))
        (is (= 3 (count (suites with-crash))))
        (is (= "" (system-err-of crash-suite)))))))

(deftest the-reporter-keeps-warnings-from-on-diagnostics
  (let [dir (str (fs/create-temp-dir {:prefix "junit-warn"}))
        path (str (fs/path dir "r.xml"))
        shared (atom {:scenarios [] :run-ctx nil})
        r1 (ju/make-reporter {:path path :shared-state shared})
        r2 (ju/make-reporter {:path path :shared-state shared})
        [s1 s2] (two-feature-scenarios)]
    (try
      ;; two groups of one invocation, each reporting the same config lint
      (doseq [[r sc] [[r1 s1] [r2 s2]]]
        (reporter/on-run-start r run-ctx)
        (reporter/on-diagnostics r (select-keys lint-diagnostics [:config-lints]))
        (reporter/on-scenario-complete r sc)
        (reporter/on-run-end r {:exit-code 0}))
      (let [xml (slurp path)]
        (is (true? (xsd-valid? xml)))
        (doseq [suite (suites xml)]
          (is (= "Config warning: unknown top-level config key :runer [/proj/sl/shiftlefter.edn]\n"
                 (system-err-of suite))
              "once per suite, not once per group")))
      (finally (fs/delete-tree dir)))))

;; -----------------------------------------------------------------------------
;; sl-d3ug: a step error's :type is the stepdef's own ex-data — any value
;; -----------------------------------------------------------------------------

(defn- failing-with-type [t]
  (scenario {:name "typed" :feature "F" :status :failed
             :steps [(step "Then" "it fails" :failed
                           {:type :step/exception :message "nope" :exception-class "clojure.lang.ExceptionInfo"
                            :data {:type t}})]}))

(deftest a-step-error-type-of-any-value-names-the-failure
  (testing "a string :type (a common Clojure idiom) is the failure's type, never a crash"
    (let [xml (doc [(failing-with-type "validation")])]
      (is (xsd-valid? xml))
      (is (str/includes? xml "<failure type=\"validation\""))))
  (testing "a number, a map: their printed form"
    (is (str/includes? (doc [(failing-with-type 42)]) "<failure type=\"42\""))
    (is (xsd-valid? (doc [(failing-with-type {:k 1})]))))
  (testing "keywords and symbols keep the qualified spelling"
    (is (str/includes? (doc [(failing-with-type :app/invalid)]) "<failure type=\"app/invalid\""))
    (is (str/includes? (doc [(failing-with-type 'app/invalid)]) "<failure type=\"app/invalid\""))
    (is (str/includes? (doc [(failing-with-type :plain)]) "<failure type=\"plain\"")))
  (testing "the CRASH writer rebuilds the same document: it renders too (condition 5)"
    (let [crash {:exception-class "java.lang.RuntimeException" :message "later" :run-id "r"}
          xml (ju/build-document [(failing-with-type "validation")] run-ctx nil crash)]
      (is (xsd-valid? xml))
      (is (str/includes? xml "<failure type=\"validation\""))
      (is (str/includes? xml "type=\"crash\"")))))

(deftest a-scenario-error-type-of-any-value-names-the-error
  (testing "the :error arm shares the same naming"
    (let [sc (assoc (scenario {:name "e" :feature "F" :status :error :steps []})
                    :error {:type "hook-string" :message "x"})
          xml (doc [sc])]
      (is (xsd-valid? xml))
      (is (str/includes? xml "<error type=\"hook-string\"")))))

;; -----------------------------------------------------------------------------
;; sl-8z3v: every attribute and text node is cleaned, centrally
;; -----------------------------------------------------------------------------

(deftest control-characters-anywhere-never-cost-the-report
  (testing "a login function whose error holds BEL: the whole report parses, the failure stays visible"
    (let [m (matrix-record [{:subject :admin :interface :web :status :unprovisioned
                             :unprovisioned {:kind :macro :recipe "admin logs in" :step ":admin clicks Login.submit"
                                             :error (str "login refused" bel " here")}}]
                           [] {:exit-code 1})
          xml (ju/build-document [(scenario {:name "p" :feature "F" :status :passed
                                             :steps [(step "Given" "a" :passed)]})]
                                 run-ctx nil nil m)]
      (is (not (str/includes? xml bel)) "no raw BEL in the file")
      (is (xsd-valid? xml))
      (is (= :testsuites (:tag (parse xml))))
      (is (str/includes? xml "<failure type=\"unprovisioned\" message=\"UNPROVISIONED (fails the run): &quot;admin logs in&quot; failed at &quot;:admin clicks Login.submit&quot; — login refused\uFFFD here\"/>"))
      (is (str/includes? xml "name=\"p\"") "the ordinary scenario result is still there")))
  (testing "a check's line with ESC colour and NUL"
    (let [m (matrix-record [] [(mx-check :denial (str "Ad" nul "min") :guest :denied/redirect
                                         (assoc let-in :answer :let-in) :escalation)]
                           {:exit-code 1})
          xml (ju/build-document [] run-ctx nil nil m)]
      (is (not (str/includes? xml nul)))
      (is (xsd-valid? xml))))
  (testing "an xpass message, a hook error message — attributes the old call sites missed"
    (let [sc (assoc (scenario {:name "x" :feature "F" :status :passed :steps []})
                    :xpass {:message (str "claim false" bel esc "[31m red")})
          xml (doc [sc])]
      (is (not (str/includes? xml bel)))
      (is (not (str/includes? xml esc)))
      (is (xsd-valid? xml)))))

;; -----------------------------------------------------------------------------
;; sl-nh14: a subject type's namespace is kept in every case name
;; -----------------------------------------------------------------------------

(deftest same-local-name-subjects-get-distinct-case-names
  (let [m (matrix-record
           [{:subject :shop/admin :interface :web :status :provisioned :login {:kind :anonymous :ms 1}}
            {:subject :blog/admin :interface :web :status :provisioned :login {:kind :anonymous :ms 1}}]
           [(mx-check :denial "Admin" :shop/admin :denied/redirect refused :match)
            (mx-check :denial "Admin" :blog/admin :denied/redirect let-in :escalation)]
           {:exit-code 1})
        xml (ju/build-document [] run-ctx nil nil m)
        cases (filter #(= :testcase (:tag %)) (:content (suite-of xml)))
        by-name (into {} (map (fn [c] [(get-in c [:attrs :name]) c])) cases)]
    (is (xsd-valid? xml))
    (is (= (count cases) (count (distinct (map (comp (juxt :classname :name) :attrs) cases))))
        "every classname/name pair is unique")
    (is (contains? by-name "login · shop/admin"))
    (is (contains? by-name "login · blog/admin"))
    (is (empty? (:content (by-name "Admin · shop/admin"))) "the shop admin's match passes")
    (is (= :failure (:tag (first (:content (by-name "Admin · blog/admin"))))) "the blog admin's escalation is ITS failure")))

(deftest only-xml-chars-reach-the-file
  ;; sl-w2d5 (Warden A31): the clean-up covered C0 only, so U+FFFE or U+FFFF
  ;; in a name or message (page text) made the file unparseable. An
  ;; allow-list of XML 1.0's Char production; everything else is U+FFFD.
  (let [bad (fn [cp] (String. (Character/toChars cp)))
        lone-high (str (char 0xD800))
        lone-low (str (char 0xDC00))
        emoji (bad 0x1F600)]
    (testing "outside Char: replaced"
      (doseq [s [(bad 0xFFFE) (bad 0xFFFF) lone-high lone-low (str (char 0x0B)) (str (char 0x1F))]]
        (is (= "a\uFFFDb" (ju/clean (str "a" s "b"))) (format "U+%04X" (int (first s))))))
    (testing "inside Char: kept"
      (doseq [s ["\t" "\n" "\r" " " "\uD7FF" "\uE000" "\uFFFD" emoji (bad 0x10FFFF) "é" "日本"]]
        (is (= (str "a" s "b") (ju/clean (str "a" s "b"))) (pr-str s))))
    (testing "a document whose names and messages carry them parses"
      (let [xml (doc [(scenario {:name (str "n" (bad 0xFFFF)) :feature (str "F" (bad 0xFFFE)) :status :failed
                                 :steps [(step "Given" (str "t" lone-high) :failed)]})])]
        (is (xsd-valid? xml))
        (is (= :testsuites (:tag (parse xml))))))))
