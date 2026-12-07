(ns shiftlefter.runner.report.html-test
  "Unit + corpus tests for the native HTML run report (sl-muq9).

   The document is a viewer: the EDN data island is the sole source of
   truth, so correctness is netted by SLICING the island and re-reading it
   with clojure.edn — there is deliberately NO byte-golden on the HTML
   itself (styling churn would make it meaningless; the island compare is
   the real lock). Renderer behavior that only exists in the browser
   (default-open, toggles) is locked structurally against the JS source and
   covered by the fit-pass eyeball."
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [shiftlefter.corpus.harness :as harness]
            [shiftlefter.gherkin.api :as api]
            [shiftlefter.gherkin.pickler :as pk]
            [shiftlefter.runner.report.html :as html]
            [shiftlefter.runner.reporter :as reporter]
            [shiftlefter.stepengine.macros :as macros]
            [shiftlefter.stepengine.registry :as registry]))

(defn- clean-registry-fixture [f]
  (registry/clear-registry!)
  (f)
  (registry/clear-registry!))

(use-fixtures :each clean-registry-fixture)

;; -----------------------------------------------------------------------------
;; Fixtures / helpers
;; -----------------------------------------------------------------------------

(def ^:private esc (str (char 0x1b)))   ; ANSI escape introducer

(def ^:private run-ctx
  {:run-id "r-1" :project-name "demo" :version "0.5.1" :mode :shifted
   :started-at "2026-07-09T03:00:00" :project-root "/proj"
   :allow-pending? false})

(def ^:private run-summary
  {:run-id "r-1" :exit-code 1 :status :failed
   :counts {:passed 1 :failed 1 :pending 0 :skipped 0}})

(defn- step
  ([kw text status] (step kw text status nil))
  ([kw text status error]
   (cond-> {:step {:step/keyword kw :step/text text} :status status :duration-ms 1.0}
     error (assoc :error error))))

(defn- scenario
  "Build a scrubbed scenario envelope (through the REAL scenario-envelope seam)."
  [{:keys [name feature status steps line tags]}]
  (reporter/scenario-envelope
   {:status status
    :duration-ms 2.0
    :plan {:plan/pickle (cond-> {:pickle/id (java.util.UUID/randomUUID)
                                 :pickle/name name
                                 :pickle/feature-name feature
                                 :pickle/source-file "/proj/features/x.feature"
                                 :pickle/location {:line (or line 1)}}
                          tags (assoc :pickle/tags tags))}
    :steps steps}))

(defn- exc [msg cls] {:type :step/exception :message msg :exception-class cls})

(defn- island-of
  "Slice the EDN data island out of a document string, raw."
  [doc]
  (let [marker "id=\"run-data\">"
        start (long (+ (str/index-of doc marker) (count marker)))
        end (long (str/index-of doc "</script>" start))]
    (subs doc start end)))

(defn- doc-and-island
  "Build a document from island parts; return [doc parsed-island]."
  [scenarios & {:keys [ctx summary diagnostics]}]
  (let [doc (html/build-document {:run-ctx (or ctx run-ctx)
                                  :scenarios (vec scenarios)
                                  :diagnostics diagnostics
                                  :summary (or summary run-summary)})]
    [doc (edn/read-string (island-of doc))]))

;; -----------------------------------------------------------------------------
;; AC2: the island is the sole source of truth and round-trips as EDN
;; -----------------------------------------------------------------------------

(deftest island-round-trips
  (let [envs [(scenario {:name "p" :feature "F" :status :passed
                         :tags [{:name "@smoke"}]
                         :steps [(step "Given" "a" :passed)]})
              (scenario {:name "f" :feature "F" :status :failed
                         :steps [(step "Then" "b" :failed (exc "boom" "E"))]})]
        [_doc island] (doc-and-island envs)]
    (testing "island carries run-ctx + envelopes + summary, byte-faithfully"
      (is (= run-ctx (:run-ctx island)))
      (is (= (vec envs) (:scenarios island)))
      (is (= run-summary (:summary island))))
    (testing "island is edn-safe (invariant 3 survives emission)"
      (is (reporter/edn-safe? island)))
    (testing "tags visible in the data"
      (is (= "@smoke" (-> island :scenarios first :plan :plan/pickle
                          :pickle/tags first :name))))))

(deftest island-carries-poll-counts-on-steps
  ;; sl-tcsq: the HTML step row's data — the digest rides the island through
  ;; the real envelope seam; non-polling steps carry no key.
  (let [digest {:attempts 3 :answered 1 :threw 0 :observation-throws 0}
        env (scenario {:name "p" :feature "F" :status :passed
                       :steps [(step "Given" "a" :passed)
                               (assoc (step "When" "the oracle" :passed) :poll-counts digest)]})
        [_doc island] (doc-and-island [env])
        steps (-> island :scenarios first :steps)]
    (is (= digest (:poll-counts (second steps))))
    (is (not (contains? (first steps) :poll-counts)))))

(deftest island-carries-hooks-and-schedule
  ;; sl-esq: hook records and derived scheduling ride the island so the
  ;; client renderer (locked below) has them; hook-less envelopes carry
  ;; neither key.
  (let [hooked (reporter/scenario-envelope
                {:status :passed
                 :duration-ms 2.0
                 :plan {:plan/pickle {:pickle/id (java.util.UUID/randomUUID)
                                      :pickle/name "h" :pickle/feature-name "F"
                                      :pickle/source-file "/proj/features/x.feature"
                                      :pickle/location {:line 1}}
                        :plan/schedule {:serial? true :reason [:hook "reset-db"]}}
                 :steps [(step "Given" "a" :passed)]
                 :hooks [{:name "reset-db" :phase :before :status :ok
                          :duration-ms 1.2 :contributed [:seed/user-id]}
                         {:name "reset-db" :phase :after :status :ok
                          :duration-ms 0.4}]})
        plain (scenario {:name "p" :feature "F" :status :passed
                         :steps [(step "Given" "a" :passed)]})
        [_doc island] (doc-and-island [hooked plain])]
    (is (reporter/edn-safe? island))
    (is (= [:seed/user-id]
           (-> island :scenarios first :hooks first :contributed)))
    (is (= {:serial? true :reason [:hook "reset-db"]}
           (-> island :scenarios first :schedule)))
    (is (not (contains? (-> island :scenarios second) :hooks)))
    (is (not (contains? (-> island :scenarios second) :schedule)))))

(deftest selection-story-in-run-ctx
  (testing "AC3/AC4: a filter-active run-ctx carries :selection through the island"
    (let [ctx (assoc run-ctx :selection {:selected 1 :filtered-out 3
                                         :filter {:include #{"@smoke"}}})
          [_doc island] (doc-and-island [(scenario {:name "p" :feature "F" :status :passed
                                                    :steps [(step "Given" "a" :passed)]})]
                                        :ctx ctx)]
      (is (= {:selected 1 :filtered-out 3 :filter {:include #{"@smoke"}}}
             (-> island :run-ctx :selection))))))

;; -----------------------------------------------------------------------------
;; AC6: hostile data stays inert
;; -----------------------------------------------------------------------------

(deftest hostile-scenario-name-is-inert
  (let [nasty "<script>alert(1)</script>"
        [doc island] (doc-and-island
                      [(scenario {:name nasty :feature "F" :status :failed
                                  :steps [(step "Then" (str "x " nasty) :failed
                                                (exc (str "err " nasty) "E"))]})])]
    (testing "no raw script-open/close from data anywhere in the document"
      (is (not (str/includes? doc "<script>alert")))
      ;; the ONLY </script> occurrences are the island's and the renderer's
      ;; own closing tags — data cannot terminate the island early
      (is (= 2 (count (re-seq #"</script" doc)))))
    (testing "the name survives as pure data through the island"
      (is (= nasty (-> island :scenarios first :plan :plan/pickle :pickle/name))))
    (testing "the renderer never uses innerHTML (textContent-only contract)"
      (is (not (str/includes? (slurp (io/resource "report/report.js"))
                              "innerHTML"))))))

(deftest hostile-keyword-is-stringified-and-inert
  ;; sl-27uh: a keyword NAME carrying </script> prints OUTSIDE any string
  ;; literal, where escape-island cannot reach it — the coupling the
  ;; hostile-STRING test above cannot catch. The seam fix: scrub (via the
  ;; tightened edn-safe?) stringifies non-round-tripping tokens, so the
  ;; hostile text reaches the island only inside an escapable string.
  (let [nasty (keyword "</script><script>alert(1)</script>")
        [doc island] (doc-and-island
                      [(scenario {:name "k" :feature "F" :status :failed
                                  :steps [(step "Then" "x" :failed
                                                {:type :step/exception
                                                 :message "boom"
                                                 :data {:got nasty}})]})])]
    (testing "the island survives: data cannot terminate the script element"
      (is (not (str/includes? doc "<script>alert")))
      (is (= 2 (count (re-seq #"</script" doc)))))
    (testing "the token arrives as its pr-str STRING, data preserved"
      (is (= ":</script><script>alert(1)</script>"
             (-> island :scenarios first :steps first :error :data :got))))))

(deftest an-unescapable-token-is-carried-as-a-string-never-a-throw
  ;; sl-ktzu (Warden A32): (keyword "x<" "script") genuinely round-trips EDN
  ;; — it passes edn-safe? and sails through scrub untouched — yet prints
  ;; :x</script, raw, and EDN has no \uXXXX escapes inside a token. The
  ;; guard used to THROW (exit 3, no HTML, the verdict lost). Now the token
  ;; rides as its pr-str string, which escape-island escapes: never a
  ;; breakable island, never a reporter throw.
  (doseq [hostile [(keyword "x<" "script") (keyword "a<!--b") (symbol "s</x")]]
    (testing (pr-str hostile)
      (is (reporter/edn-safe? hostile)
          "precondition: the token is genuinely EDN-native; scrub passes it")
      (let [edn-str (html/island-edn {:run-ctx {:x hostile :k {hostile [hostile]}}
                                      :scenarios []
                                      :diagnostics nil
                                      :summary {}})
            back (edn/read-string edn-str)]
        (is (not (re-find #"</|<!--" edn-str)) "nothing in the island can end the script element")
        (is (= (pr-str hostile) (get-in back [:run-ctx :x])) "the token arrives as its printed string")
        (is (= [(pr-str hostile)] (get-in back [:run-ctx :k (pr-str hostile)])))))))

(deftest the-backstop-degrades-instead-of-throwing
  ;; Should a violation ever survive the token pass, the island is written
  ;; again with every keyword, symbol and character as a string: a form
  ;; that cannot carry a raw '<' outside a string literal.
  (let [edn-str (with-redefs [html/stringify-breaking-tokens identity]
                  (html/island-edn {:run-ctx {:x (keyword "x<" "script")} :scenarios [] :diagnostics nil :summary {}}))]
    (is (not (re-find #"</|<!--" edn-str)))
    (is (= ":x</script" (get-in (edn/read-string edn-str) [":run-ctx" ":x"])))))

(deftest ansi-stripped-from-island-strings
  (let [[_doc island] (doc-and-island
                       [(scenario {:name "colors" :feature "F" :status :passed
                                   :steps [(step "Given" (str esc "[31m" "red" esc "[0m text")
                                                 :passed)]})])]
    (is (= "red text" (-> island :scenarios first :steps first :step :step/text)))))

(deftest island-immune-to-ambient-printer-bindings
  ;; clojure.main (every CLI run) binds *print-namespace-maps* true, and a
  ;; REPL can bind *print-length*. Either would corrupt the island — the JS
  ;; parser doesn't expand #:pickle{...} syntax, and truncation is silent
  ;; data loss. Emission must pin the printer dynvars.
  (binding [*print-namespace-maps* true
            *print-length* 3]
    (let [doc (html/build-document {:run-ctx run-ctx
                                    :scenarios [(scenario {:name "p" :feature "F" :status :passed
                                                           :steps [(step "Given" "a" :passed)
                                                                   (step "And" "b" :passed)
                                                                   (step "And" "c" :passed)
                                                                   (step "And" "d" :passed)
                                                                   (step "And" "e" :passed)]})]
                                    :diagnostics nil
                                    :summary run-summary})
          raw (island-of doc)
          island (edn/read-string raw)]
      (is (str/includes? raw ":pickle/source-file")
          "no #:pickle{...} namespace-map syntax in the island")
      (is (not (str/includes? raw "...")) "no *print-length* truncation")
      (is (= 5 (-> island :scenarios first :steps count))))))

(deftest multibyte-text-round-trips
  (let [name "em—dash ✓ → done"
        [_doc island] (doc-and-island
                       [(scenario {:name name :feature "F" :status :passed
                                   :steps [(step "Given" "a" :passed)]})])]
    (is (= name (-> island :scenarios first :plan :plan/pickle :pickle/name)))))

(deftest island-carries-attachments
  ;; sl-l9nj: refs ride the island untouched at both levels; the renderer
  ;; side is locked structurally (renderer-structural-locks below).
  (let [ref #:attachment{:kind :screenshot :path "attachments/f/shot.png"
                         :media-type "image/png" :bytes 42
                         :source [:hook "shot"]}
        env (reporter/scenario-envelope
             {:status :passed
              :plan {:plan/pickle {:pickle/id (java.util.UUID/randomUUID)
                                   :pickle/name "f" :pickle/feature-name "F"
                                   :pickle/source-file "/proj/features/x.feature"
                                   :pickle/location {:line 1}}}
              :steps [{:step {:step/keyword "Given" :step/text "a"}
                       :binding {}
                       :status :passed
                       :attachments [ref]}]
              :attachments [ref]})
        [_doc island] (doc-and-island [env])]
    (is (= [ref] (-> island :scenarios first :attachments))
        "scenario-level refs round-trip the island")
    (is (= [ref] (-> island :scenarios first :steps first :attachments))
        "step-level refs round-trip the island")))

;; -----------------------------------------------------------------------------
;; AC1/AC7/AC9: self-contained shell — offline, one style block, noscript
;; -----------------------------------------------------------------------------

(deftest document-is-self-contained
  (let [[doc _] (doc-and-island [(scenario {:name "p" :feature "F" :status :passed
                                            :steps [(step "Given" "a" :passed)]})])]
    (testing "zero external URLs / fetch surfaces anywhere in the document"
      (is (zero? (count (re-seq #"(?i)https?://" doc))))
      (is (not (re-find #"(?i)@import" doc)))
      (is (not (re-find #"(?i)<link" doc)))
      (is (not (re-find #"(?i)\bfetch\s*\(" doc))))
    (testing "shell shape: doctype, one style block, island + renderer scripts"
      (is (str/starts-with? doc "<!DOCTYPE html>"))
      (is (= 1 (count (re-seq #"<style>" doc))))
      (is (= 1 (count (re-seq #"<script type=\"application/edn\"" doc))))
      (is (= 2 (count (re-seq #"<script" doc)))))
    (testing "noscript note present"
      (is (str/includes? doc "<noscript>")))
    (testing "both color schemes styled from one block"
      (is (str/includes? doc "prefers-color-scheme")))))

;; -----------------------------------------------------------------------------
;; AC4/AC7 structural: renderer behavior locked against the JS source
;; (browser-only behavior; the fit-pass eyeball is the live check)
;; -----------------------------------------------------------------------------

(deftest renderer-structural-locks
  (let [js (slurp (io/resource "report/report.js"))]
    (testing "failures + errors default-open"
      (is (str/includes? js "details.open = red")))
    (testing "expand-all / collapse-all + failures-only toggle exist"
      (is (str/includes? js "setAllOpen"))
      (is (str/includes? js "failures-only")))
    (testing "D6 macro rules: child marker + dual attribution"
      (is (str/includes? js "\"+ [\""))
      (is (str/includes? js "via macro '")))
    (testing "sl-esq: hook lines render around the steps list"
      (is (str/includes? js "renderHookLine"))
      (is (str/includes? js ":contributed")))
    (testing "sl-esq: derived-scheduling chip, never pretending authorship"
      (is (str/includes? js "tag derived"))
      (is (str/includes? js "\"via \" + reasonText")))
    (testing "sl-l9nj: attachments render behind the safe-path gate"
      (is (str/includes? js "renderAttachment"))
      (is (str/includes? js "safeRelPath"))
      (is (str/includes? js "img.src = path")
          "the ONE sanctioned src assignment — property on a created node")
      (is (str/includes? js "mediaType.startsWith(\"image/\")"))
      (is (str/includes? js ".includes(\"..\")")
          "dot-dot segments rejected explicitly")
      (is (str/includes? js ":attachment/error")
          "failed captures render visibly"))
    (testing "sl-t86d: the header badge speaks the whole verdict vocabulary"
      (is (str/includes? js "TOC_STATUS[status]")
          "renderHeader consults TOC_STATUS — exit 3 reads CRASHED, never FAILED")
      (is (str/includes? js "\":crashed\": [\"CRASHED\", \"st-error\"]")))
    (testing "sl-n6io: the crash line names the crashed scenario when the record carries one"
      (is (str/includes? js "function appendCrashLine(header, runCtx, summary)")
          "runCtx is threaded in — the project root relativizes the file")
      (is (str/includes? js "\" — in scenario \" +"))
      (is (str/includes? js "relativePath(k(runCtx, \":project-root\"), k(scenario, \":source-file\"))"))
      (is (= 2 (count (re-seq #"appendCrashLine\(header, runCtx, summary\);" js)))
          "both call sites — the run header and the invocation TOC — pass runCtx"))
    (testing "sl-t86d: the st-error badge is actually styled"
      (is (str/includes? (slurp (io/resource "report/report.css"))
                         ".run-status.st-error")
          "PLANNING FAILED / DEGRADED / CRASHED badges need a background"))
    (testing "sl-617t: the abort vocabulary — HELD rows, the held count, the
              abort header line"
      (is (str/includes? js "\"st-held\": \"HELD\""))
      (is (str/includes? js "heldSuffix(scenario)"))
      (is (str/includes? js "\"aborted after scenario \""))
      (is (str/includes? js "heldCount + \" held\""))
      (is (str/includes? (slurp (io/resource "report/report.css"))
                         ".status-word.st-held")
          "the HELD word is styled"))
    (testing "sl-190x: the hold family — HELD extends to @blocked with the
              measured outcome, the XPASS row + block, the planning-held
              list under the counts, the tracker link"
      (is (str/includes? js "if (k(scenario, \":held\")) {\n    return \"st-held\";")
          "any :held record is HELD — aborted and blocked alike, never forked")
      (is (str/includes? js "function blockedHeldPhrase(held)"))
      (is (str/includes? js "\" (blocked scenario passed)\""))
      (is (str/includes? js "el(\"div\", \"error-detail xpass\")"))
      (is (str/includes? js "function appendHeldList(header, summary)"))
      (is (str/includes? js "[\":aborted\", \":blocked\"].includes(k(e, \":reason\"))")
          "engine-held scenarios are rows already; the list renders planning holds")
      (is (str/includes? js "function refLink(record)"))
      (is (str/includes? js "a.href = url"))
      (is (str/includes? js "if (k(scenario, \":held\")) return false;")
          "a held scenario is never red")
      (is (str/includes? js "xpassCount + \" xpass\""))
      (let [css (slurp (io/resource "report/report.css"))]
        (is (str/includes? css ".held-list"))
        (is (str/includes? css ".ref-link"))))
    (testing "sl-54jn: every row says the scenario verdict word — a :failed
              scenario is FAILED however its step failed; the class is detail"
      (is (str/includes? js "if (status === \":failed\") {\n    return \"st-failed\";")
          "the scenario row: :failed is FAILED, no exception-class fork")
      (is (not (str/includes? js "thrownUnclassified"))
          "the JUnit-borrowed thrown→ERROR split is gone from the viewer")
      (is (str/includes? js "const statusClass = \"st-\" + (status || \":unknown\").slice(1);")
          "the step row says the step's own status word")
      (is (str/includes? js "const ERROR_CLASS_GLOSS = {"))
      (is (str/includes? js "el(\"div\", \"error-class\", \"class: \" + errorClass.slice(1)")
          "the class renders as a detail line under the step")
      (is (str/includes? (slurp (io/resource "report/report.css")) ".error-class")
          "the class line is styled"))))

(deftest the-matrix-record-rides-the-island-and-the-renderer-draws-it
  ;; sl-beaw (S23): the record on the summary reaches the island untouched;
  ;; the renderer has a section for it — bounds first, two grids apart.
  (let [record {:status :ran :group "app" :reason nil
                :bounds {:unmeasured ["Reports"] :regions-no-door ["Nav"]}
                :sessions [{:subject :guest :interface :web :status :provisioned :login {:kind :anonymous :ms 100}}]
                :pages [{:page "Admin" :recognition :landmark :any? false :allowed [:admin]
                         :denied [{:subject :guest :expected :denied/redirect :interface :web}]}]
                :controls []
                :checks [{:check :denial :page "Admin" :subject :guest :interface :web :expected :denied/redirect
                          :expected-from :default :expected-at 2 :door "/admin"
                          :seen {:outcome :named :answer :denied/redirect :first-seen-ms 0 :settled-ms 500}
                          :verdict :match}]
                :result {:exit-code 0 :page-denials {:of 1 :demonstrated 1 :vacuous 0}}}
        [_ island] (doc-and-island [] :summary (assoc run-summary :matrix record :scenario-exit-code 1))]
    (is (= record (get-in island [:summary :matrix])))
    (is (= 1 (get-in island [:summary :scenario-exit-code])))
    (let [js (slurp (io/resource "report/report.js"))
          css (slurp (io/resource "report/report.css"))]
      (is (str/includes? js "function renderMatrix(summary)"))
      (is (str/includes? js "const matrix = renderMatrix(summary);") "wired into render()")
      (is (str/includes? js "k(matrix, \":bounds\")") "the bounds are read…")
      (is (< (str/index-of js "// the bounds FIRST (R8)") (str/index-of js "matrixGrid(\"Pages\""))
          "…and rendered before the grids")
      (is (str/includes? js "matrixGrid(\"Controls\", controlLines,") "the controls grid is its own (its rows rendered in report_smoke_test, sl-g58b)")
      (is (str/includes? js "\":session-aborted\": \"session aborted before its proof closed\""))
      (testing "rework 2: a cell's word is what was seen, its colour whether that was expected"
        (is (str/includes? js "function cellWord(check)"))
        (is (str/includes? js "cell.appendChild(el(\"div\", \"matrix-verdict\", cellWord(c)));"))
        (is (str/includes? js "if (answer === \":present\") word = \"shown\";"))
        (is (str/includes? js "word = k(check, \":expected\") === \":present\" ? \"shown, disabled\" : \"disabled\";")
            "S16 (sl-tf6n): a disabled control's word, and a shown check's 'shown, disabled' (pin P1)")
        (is (str/includes? js "word = \"let in\";"))
        (is (str/includes? js "word = \"refused · \" +"))
        (is (str/includes? js "if (verdict !== \":match\") word += \" — \" + (VERDICT_WORDS[verdict]")
            "the verdict's name rides beside a word that was not expected")
        (is (str/includes? js "if (!seen || k(seen, \":outcome\") !== \":named\") return verdictText(check);")
            "no seen answer: the verdict's own words"))
      (is (str/includes? js "startsWith(\"shiftlefter.\")") "R1: the first ShiftLefter frame beside an aborted session")
      (testing "sl-c809: the scope line last in the bounds; a dead app's counts and login"
        (is (str/includes? js "if (k(bounds, \":scope\")) row(\"scope\", k(bounds, \":scope\"));"))
        (is (< (str/index-of js "row(\"object\", k(bounds, \":object-sentence\")") (str/index-of js "row(\"scope\", k(bounds, \":scope\"))")))
        (is (< (str/index-of js "row(\"flashes\", k(bounds, \":flash-sentence\"))") (str/index-of js "row(\"scope\", k(bounds, \":scope\"))"))
            "sl-3z0k: the flashes line before the scope line")
        (is (str/includes? js "\"; the page's landmark was showing to \"") "sl-3z0k: a seen flash, in words")
        (is (str/includes? js "\" unobserved\""))
        (is (str/includes? js "UNOBSERVED (the app never answered the login; degrades the run, exit 4): ")))
      (is (not (str/includes? js "addEventListener(\"click\", () => matrix")) "nothing interactive")
      (is (str/includes? css ".matrix-grid"))
      (is (str/includes? css ".mx-fail .matrix-verdict")))))

(deftest hold-family-island-carries-the-records
  ;; sl-190x: the island is the renderer's only input — the :held and
  ;; :xpass records must survive emission intact, link included.
  (let [held (scenario {:name "Tracked" :feature "F" :status :failed
                        :steps [(step "Then" "two" :failed (exc "count mismatch" "clojure.lang.ExceptionInfo"))]})
        held (assoc held :held {:reason :blocked :tag "@blocked=PROJ-1" :ref "PROJ-1"
                                :ref-url "https://tracker/PROJ-1"
                                :outcome {:status :failed :at-step 1 :message "count mismatch"}})
        xpass (assoc (scenario {:name "Fixed" :feature "F" :status :failed :steps [(step "Given" "one" :passed)]})
                     :xpass {:reason :blocked :tag "@blocked=PROJ-2" :ref "PROJ-2"
                             :message "blocked scenario passed: remove @blocked=PROJ-2 or reopen PROJ-2"})
        [_ island] (doc-and-island [held xpass]
                                   :summary (assoc run-summary
                                                   :held [{:scenario "Draft" :reason :wip :tag "@wip"}
                                                          {:scenario "Tracked" :reason :blocked :ref "PROJ-1"}]
                                                   :counts {:passed 0 :failed 1 :pending 0 :skipped 0 :held 2 :xpass 1}))]
    (is (= "https://tracker/PROJ-1" (-> island :scenarios first :held :ref-url)))
    (is (= {:status :failed :at-step 1 :message "count mismatch"} (-> island :scenarios first :held :outcome)))
    (is (= "PROJ-2" (-> island :scenarios second :xpass :ref)))
    (is (= [:wip :blocked] (mapv :reason (-> island :summary :held))))
    (is (= 1 (-> island :summary :counts :xpass)))))

;; -----------------------------------------------------------------------------
;; AC5: macro golden parity — the same real-expansion scenario the JUnit
;; golden locks, verified structurally through the island (provenance keys
;; the renderer's D6 rules consume must survive emission intact)
;; -----------------------------------------------------------------------------

(defn- macro-scenario
  "Real macro expansion of macro_happy.feature via expand-pickle against
   auth.ini — same construction as the JUnit macro golden (sl-40to AC6)."
  []
  (let [src (slurp "test/fixtures/features/macro_happy.feature")
        {:keys [ast]} (api/parse-string src)
        {:keys [pickles]} (pk/pickles ast {} "test/fixtures/features/macro_happy.feature")
        {:keys [registry]} (macros/load-registries ["test/fixtures/macros/auth.ini"])
        {:keys [pickle]} (macros/expand-pickle {:enabled? true} (first pickles) registry)
        steps (:pickle/steps pickle)
        statuses [:failed :passed :passed :failed :skipped :skipped :skipped]
        errs {3 (exc "button missing" "clojure.lang.ExceptionInfo")}
        srs (map-indexed (fn [i s]
                           (cond-> {:step s :status (nth statuses i) :duration-ms (double i)}
                             (errs i) (assoc :error (errs i))))
                         steps)]
    (reporter/scenario-envelope
     {:status :failed :duration-ms 12.0
      :plan {:plan/pickle pickle} :steps (vec srs)})))

(deftest macro-provenance-survives-the-island
  (let [[_doc island] (doc-and-island [(macro-scenario)])
        steps (-> island :scenarios first :steps)
        wrapper (first steps)
        children (filter #(= :expanded (get-in % [:step :step/macro :role])) steps)
        failing (first (filter #(= :failed (:status %)) children))]
    (testing "authored wrapper: synthetic, :role :call, carries :step-count"
      (is (true? (get-in wrapper [:step :step/synthetic?])))
      (is (= :call (get-in wrapper [:step :step/macro :role])))
      (is (= 5 (get-in wrapper [:step :step/macro :step-count]))))
    (testing "expanded children carry key/index/call-site for the N/M marker"
      (is (= 5 (count children)))
      (is (= (range 5) (map #(get-in % [:step :step/macro :index]) children)))
      (is (every? #(= "login as alice" (get-in % [:step :step/macro :key])) children))
      (is (every? #(= 3 (get-in % [:step :step/macro :call-site :line])) children)))
    (testing "dual attribution inputs: the failing child has both the error
              and its macro provenance"
      (is (= "clojure.lang.ExceptionInfo" (get-in failing [:error :exception-class])))
      (is (= 2 (get-in failing [:step :step/macro :index]))))))

;; -----------------------------------------------------------------------------
;; AC8: loud failure on write error (reporter invariant 4)
;; -----------------------------------------------------------------------------

(deftest write-failure-throws
  ;; A path whose parent is an existing FILE cannot be mkdir'd or written —
  ;; spit throws, and on-run-end must let it propagate.
  (let [tmp (doto (java.io.File/createTempFile "sl-html" ".notdir") (.deleteOnExit))
        bad-path (str (.getPath tmp) "/report.html")
        r (html/make-reporter {:path bad-path})]
    (reporter/on-run-start r run-ctx)
    (reporter/on-scenario-complete
     r (scenario {:name "p" :feature "F" :status :passed
                  :steps [(step "Given" "a" :passed)]}))
    (is (thrown? java.io.IOException (reporter/on-run-end r run-summary)))
    (.delete tmp)))

;; -----------------------------------------------------------------------------
;; AC2/AC10: corpus run — island vs manifest (names, statuses, counts,
;; durations at-or-above floors), goldens untouched by construction (the
;; console/EDN/JUnit golden suites run elsewhere in this suite)
;; -----------------------------------------------------------------------------

(defn- island-status-mismatch
  "Nil when the island scenario envelope matches the manifest expectation.
   The four corpus statuses project onto envelope shapes: passed/pending map
   1:1; corpus failed = :failed whose first failed step has no
   :exception-class; corpus error = :failed with one."
  [{:keys [expected-status] :as _entry} env]
  (let [status (:status env)
        failing (first (filter #(and (= :failed (:status %))
                                     (not (get-in % [:step :step/synthetic?])))
                               (:steps env)))
        ex-class (get-in failing [:error :exception-class])]
    (case expected-status
      :passed (when (not= :passed status) {:actual status})
      :pending (when (not= :pending status) {:actual status})
      :failed (when-not (and (= :failed status) (nil? ex-class))
                {:actual status :exception-class ex-class})
      :error (when-not (and (= :failed status)
                            (= "clojure.lang.ExceptionInfo" ex-class))
               {:actual status :exception-class ex-class})
      ;; a lifecycle hook threw (sl-esq/sl-9009): scenario-level :error with
      ;; hook attribution, no failed step (the corpus after-throw case)
      :hook-error (when-not (and (= :error status)
                                 (nil? failing)
                                 (= :hook/after-failed
                                    (get-in env [:error :type])))
                    {:actual status
                     :error-type (get-in env [:error :type])}))))

(deftest corpus-island-vs-manifest
  (let [{:keys [manifest html-file result]}
        (harness/run-corpus! {:seed 4242 :html? true})
        doc (slurp html-file)
        island (edn/read-string (island-of doc))
        envs (:scenarios island)
        by-name (into {} (map (fn [e] [(-> e :plan :plan/pickle :pickle/name) e]))
                      envs)
        entries (:scenarios manifest)]
    (testing "run executed as designed (hook-error scenario => degraded, sl-7c7i)"
      (is (= 4 (:exit-code result)))
      (is (fs/exists? html-file)))
    (testing "every manifest scenario present in the island, none extra"
      (is (= (set (map :name entries)) (set (keys by-name)))))
    (testing "per-scenario status matches the manifest expectation"
      (doseq [entry entries
              :let [env (get by-name (:name entry))
                    mm (when env (island-status-mismatch entry env))]]
        (is (nil? mm) (pr-str (:name entry) mm))))
    (testing "per-scenario durations at-or-above their floors (floors only)"
      (doseq [entry entries
              :let [env (get by-name (:name entry))]]
        (is (>= (:duration-ms env) (:duration-floor-ms entry))
            (pr-str (:name entry)))))
    (testing "description prose rides the island (sl-v85e — the sl-9009
              head start: 10_hooks.feature planted feature+scenario prose
              precisely so this pins the real corpus text)"
      (let [hook-env (some #(when (= "10_hooks.feature"
                                     (-> % :plan :plan/pickle :pickle/source-file
                                         (str/split #"/") last))
                              %)
                           envs)
            pickle (-> hook-env :plan :plan/pickle)]
        (is (some? hook-env) "a 10_hooks scenario is in the island")
        (is (str/includes? (or (:pickle/feature-description pickle) "")
                           "Scenarios name their lifecycle hooks with @hook= value-tags"))
        (is (some #(str/includes?
                    (or (-> % :plan :plan/pickle :pickle/description) "")
                    "A named Before seeds a value into the scenario data plane")
                  envs)
            "the hooked scenario's own prose is present")))
    (testing "island summary counts consistent with the manifest"
      (let [by-status (frequencies (map :expected-status entries))
            expected {:passed (get by-status :passed 0)
                      :failed (+ (get by-status :failed 0)
                                 (get by-status :error 0))
                      :pending (get by-status :pending 0)
                      :skipped 0
                      ;; hook threw (sl-esq/sl-9009) — present in the corpus,
                      ;; so assert it rather than excluding it
                      :error (get by-status :hook-error 0)}]
        (is (= expected (select-keys (-> island :summary :counts)
                                     [:passed :failed :pending :skipped
                                      :error])))))
    (testing "island run-ctx is the enriched ctx (DP1)"
      (let [ctx (:run-ctx island)]
        (is (string? (:version ctx)))
        (is (string? (:started-at ctx)))
        (is (not (contains? ctx :mode)) "sl-6wh9: no mode on any surface")
        (is (string? (:project-name ctx)))
        (is (nil? (:selection ctx)) "no filter active => no selection key")))
    (testing "the document at corpus scale is still self-contained"
      (is (zero? (count (re-seq #"(?i)https?://" doc)))))))

;; -----------------------------------------------------------------------------
;; sl-6hsd: planning-failure report — write-planning-failure! materializes
;; the artifact the lifecycle path never reaches on exit 2
;; -----------------------------------------------------------------------------

(deftest planning-failure-report
  (let [dir (str (fs/create-temp-dir))
        path (str dir "/report.html")
        diagnostics {:undefined [{:status :undefined
                                  :step {:step/text "the gateway degrades, the client retries."
                                         :step/location {:line 4 :column 5}}
                                  :source-file "/proj/features/broken.feature"
                                  :hint {:type :grammar/prose-as-step
                                         :suggestion "This line reads like description prose."}}]
                     :errors [{:type :hooks/unknown-name
                               :message "Unknown hook name(s): [nope]"}]
                     :counts {:undefined-count 1 :total-issues 2}}
        summary {:run-id "r-2" :exit-code 2 :status :planning-failed
                 :counts (:counts diagnostics)}]
    (html/write-planning-failure! path run-ctx diagnostics summary)
    (let [doc (slurp path)
          island (edn/read-string (island-of doc))]
      (testing "the artifact exists and its island tells the planning story"
        (is (= [] (:scenarios island)))
        (is (= :planning-failed (-> island :summary :status)))
        (is (= 2 (-> island :summary :exit-code))))
      (testing "diagnostics ride scrubbed but shape-intact: the undefined
                step keeps its hint, the hooks error keeps its message"
        (let [undef (first (-> island :diagnostics :undefined))]
          (is (= "the gateway degrades, the client retries."
                 (-> undef :step :step/text)))
          (is (= :grammar/prose-as-step (-> undef :hint :type)))
          (is (= "This line reads like description prose."
                 (-> undef :hint :suggestion))))
        (is (= "Unknown hook name(s): [nope]"
               (-> island :diagnostics :errors first :message))))
      (testing "self-contained document, no external requests"
        (is (zero? (count (re-seq #"(?i)https?://" doc))))))))

(deftest corpus-island-selection-story
  (let [{:keys [manifest html-file]}
        (harness/run-corpus! {:seed 4242 :html? true
                              :tag-filter {:include #{"@corpus-suite"}}})
        island (edn/read-string (island-of (slurp html-file)))
        selection (-> island :run-ctx :selection)
        expected-selected (->> (:scenarios manifest)
                               (filter #(some #{"@corpus-suite"} (:tags %)))
                               count)]
    (testing "AC4: the selection story rides run-ctx when a filter is active"
      (is (= expected-selected (:selected selection)))
      (is (= (- (count (:scenarios manifest)) expected-selected)
             (:filtered-out selection)))
      (is (= {:include #{"@corpus-suite"}} (:filter selection))))
    (testing "island scenarios are exactly the selected subset"
      (is (= expected-selected (count (:scenarios island)))))))

;; -----------------------------------------------------------------------------
;; Invocation TOC (sl-n9c6)
;; -----------------------------------------------------------------------------

(deftest toc-island-round-trips
  (let [island-data {:run-ctx {:run-id "r-1" :project-name "proj" :version "0.5.5"
                               :started-at "2026-08-10T00:00:00"}
                     :toc {:groups [{:label "alpha" :path "alpha/report.html"
                                     :exit-code 0 :status :passed
                                     :counts {:passed 2 :failed 0 :pending 0 :skipped 0}}
                                    {:label "beta" :path "beta/report.html"
                                     :exit-code 2 :status :planning-failed}
                                    {:label "gamma" :exit-code 2 :status :planning-failed}]}
                     :summary {:run-id "r-1" :exit-code 2 :status :planning-failed}}
        doc (html/build-document island-data)
        island (edn/read-string (island-of doc))]
    (testing "TOC island round-trips: declaration order, statuses, link paths"
      (is (= (:toc island-data) (:toc island)))
      (is (= (:summary island-data) (:summary island)))
      (is (= ["alpha" "beta" "gamma"]
             (mapv :label (get-in island [:toc :groups])))))))

(deftest write-invocation-toc-primary-and-copy
  (let [dir (str (fs/create-temp-dir {:prefix "sl-toc-test-"}))]
    (try
      (let [primary (str (fs/path dir "run" "report.html"))
            stable (str (fs/path dir "stable.html"))
            island {:run-ctx {:run-id "r"} :toc {:groups []}
                    :summary {:run-id "r" :exit-code 0 :status :passed}}]
        (html/write-invocation-toc! primary stable island)
        (testing "primary written; stable path is a byte copy (l9nj idiom)"
          (is (fs/exists? primary))
          (is (= (slurp primary) (slurp stable))))
        (testing "nil primary writes the stable path only (all-groups-planning-failed edge)"
          (fs/delete primary)
          (html/write-invocation-toc! nil stable island)
          (is (not (fs/exists? primary)))
          (is (fs/exists? stable))))
      (finally (fs/delete-tree dir)))))
