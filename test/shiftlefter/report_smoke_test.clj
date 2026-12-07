(ns shiftlefter.report-smoke-test
  "Runtime smoke for the shipped HTML report renderer (sl-t0r9).

   The t86d escape class this gates: resources/report/report.js renders
   client-side on DOMContentLoaded, so a runtime error (the t86d
   ReferenceError) blanks every `--html` report while exit codes, counts,
   and the EDN island stay perfect — bin/sieve-js is syntax-only and the
   JVM golden tests slurp-assert strings without executing JS. This test
   EXECUTES the renderer: it materializes a page for every verdict status
   through the REAL reporter seams (generated at test time, never frozen
   fixtures — the islands ride the reporter's own emitters so they cannot
   drift), then node+jsdom loads each page and fails on an empty #app or
   any console/window error (test/report_smoke/smoke.js, adapted from the
   Warden pass-2 Q3 harness).

   Self-skips (the daemon-suite pattern): node absent, or jsdom's one-time
   `npm ci` fetch failing (first run needs the network; the committed
   lockfile makes it repeatable, and node_modules rides the global
   gitignore). A machine without node never runs this gate — the loud
   skip line below keeps that visible (the sl-2b2k zero-gates lesson)."
  (:require
   [babashka.fs :as fs]
   [clojure.java.shell :as shell]
   [clojure.string :as str]
   [clojure.test :refer [deftest is testing]]
   [shiftlefter.denials.plan-view :as plan-view]
   [shiftlefter.denials.record :as record]
   [shiftlefter.runner.report.html :as html]
   [shiftlefter.runner.reporter :as reporter]))

(def ^:private smoke-dir "test/report_smoke")

(def ^:private gap-fixtures
  "sl-pr19: one gap of each kind and shape, as `planner/gaps` gives them."
  [{:subject :reviewer :interfaces [:web] :kind :costume-layer :wears :reviewer-jacket :checks 3}
   {:subject :editor :interfaces [:web] :kind :costume :checks 1}
   {:subject :admin :interfaces [:web] :kind :costume-layer :recipe "admin logs in"
    :persona :admin/alicia :wears :alicia-jacket :checks 2}
   {:subject :guest :interfaces [:web] :kind :no-session :checks 4}])

(def ^:private g58b-matrix
  "sl-g58b: a ran matrix carrying the four things the grid used to leave
   out — a hand-written control row (no :allowed line) seen present, a
   member whose closing revisit is a broken entitlement (lost at its last
   proving page), a guest refusal that matched after the page's landmark
   showed (a flash), and a session whose browser could not be started.
   Checked against the record spec in the test, so it cannot drift."
  (let [named (fn [answer] {:outcome :named :answer answer :grade :landmark :first-seen-ms 0 :settled-ms 500})]
    {:status :ran :group "app"
     :bounds {:unmeasured [] :regions-no-door []}
     :timing {:web {:deadline-ms 5000 :interval-ms 100 :settle-ms 500 :quiet-ms 5000}}
     :sessions [{:subject :guest :interface :web :status :provisioned :login {:kind :anonymous :ms 10}}
                {:subject :member :interface :web :status :provisioned :login {:kind :macro :recipe "member logs in" :ms 900}}
                {:subject :visitor :interface :web :status :unprovisioned
                 :unprovisioned {:kind :anonymous :error "session not created: Chrome failed to start" :class :observation :stage :launch}}]
     :pages [{:page "Dashboard" :recognition :landmark :any? false :allowed [:member]
              :denied [{:subject :guest :interface :web :expected :denied/redirect}]}]
     :controls []
     :checks [{:check :denial :page "Dashboard" :door "/dashboard" :subject :guest :interface :web
               :expected :denied/redirect :expected-from :default :expected-at 2
               :seen (assoc (named :denied/redirect) :flash {:landmark-seen-at 0 :refusal-first-seen-at 400})
               :verdict :match}
              {:check :refusal :control "Nav.dashboard-link" :on-page "Dashboard" :subject :guest :interface :web
               :expected :denied/absent :expected-from :cell :expected-at 9
               :seen {:outcome :named :answer :present :visible-after-ms 0 :on-page "Dashboard" :window-ms 5000}
               :verdict :escalation}
              {:check :allowed :page "Dashboard" :door "/dashboard" :subject :member :interface :web
               :expected :allowed :expected-from :allowed :expected-at 4 :proves :first
               :seen (named :let-in) :verdict :match}
              {:check :allowed :page "Dashboard" :door "/dashboard" :subject :member :interface :web
               :expected :allowed :expected-from :allowed :expected-at 4 :proves :last :revisit true
               :seen (named :denied/redirect) :verdict :broken-entitlement}]
     :result {:exit-code 4 :page-denials {:of 1 :demonstrated 1 :vacuous 0}
              :failures {:escalation 1 :broken-entitlement 1 :class-mismatch 0 :unclassified 0 :unobserved 0}
              :unprovisioned 1 :logins-unobserved 1 :unprovisionable 0}}))

(defn- sh-safe [& args]
  (try (apply shell/sh args)
       (catch java.io.IOException _ nil)))

;; ---------------------------------------------------------------------------
;; page generation — every verdict status through the real reporter seams
;; (scenario shapes from the Warden Q3 gen.clj)
;; ---------------------------------------------------------------------------

(def ^:private run-ctx
  {:run-id "r-1" :project-name "demo" :version "0.5.5"
   :started-at "2026-08-23T23:00:00" :project-root "/proj"
   :allow-pending? false})

(defn- step
  ([kw text status] (step kw text status nil))
  ([kw text status error]
   (cond-> {:step {:step/keyword kw :step/text text} :status status :duration-ms 1.0}
     error (assoc :error error))))

(defn- scenario [{:keys [name feature status steps line tags]}]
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

(def ^:private exc
  ;; markup-hostile on purpose: the message must survive HTML escaping
  {:type :step/exception :message "boom <b>x</b> </script"
   :exception-class "java.lang.RuntimeException"})

(defn- scen-pass []
  (scenario {:name "p" :feature "F" :status :passed
             :steps [(step :given "a" :passed)
                     ;; sl-tcsq: a polled oracle — exercises the renderer's
                     ;; `(N polls)` arm on every generated page.
                     (assoc (step :then "b" :passed)
                            :poll-counts {:attempts 3 :answered 1 :threw 0
                                          :observation-throws 0})
                     ;; sl-37b2: a passed step carrying an identity finding —
                     ;; exercises the renderer's finding block (markup-hostile
                     ;; message on purpose).
                     (assoc (step :and "c" :passed)
                            :identity-findings
                            [{:type :identity/drift :ref "Checkout.submit" :interface :web
                              :declared {:role "button" :name "Place order"}
                              :found {:role "button" :name "Pay <b>now</b>"}
                              :message "Checkout.submit: declared button \"Place order\", found button \"Pay <b>now</b>\""}])]}))

(defn- scen-fail []
  (scenario {:name "f" :feature "F" :status :failed
             :steps [(step :given "a" :passed)
                     (step :when "b" :failed exc)
                     (step :then "c" :skipped)]}))

(def ^:private assertion-exc
  ;; sl-ne6x: a verify-step poll timeout — thrown (so it carries
  ;; :exception-class, the old ERROR trigger) but classed :assertion.
  {:type :step/exception
   :message "Timed out after 3006ms — should see text 'removed'. Last error: Expected element text to contain 'removed' but was 'in cart'"
   :exception-class "clojure.lang.ExceptionInfo"
   :data {:type :step/poll-timeout :elapsed-ms 3006 :deadline-ms 3000
          :deadline-source :default :interval-ms 100
          :poll-counts {:attempts 30 :answered 0 :threw 30 :observation-throws 0}
          :error/class :assertion}
   :error/class :assertion})

(defn- scen-fail-assertion []
  (scenario {:name "fa" :feature "F" :status :failed
             :steps [(step :given "a" :passed)
                     (step :then "b" :failed assertion-exc)
                     (step :then "c" :skipped)]}))

(defn- scen-pend []
  (scenario {:name "pend" :feature "G" :status :pending
             :steps [(step :given "a" :pending)]}))

(def ^:private warnings-diagnostics
  {:config-lints [{:type :config/unknown-key :key :runer
                   :message "Unknown top-level config key :runer"
                   :def-site {:file "/proj/sl/shiftlefter.edn"}}]
   :glossary-lints [{:type :glossary/override-flag-ignored
                     :path "/proj/sl/glossary/verbs.edn"
                     :message "Glossary file carries :override-defaults, which is not supported"}]
   :tag-lints [{:type :tag/skip-without-reason
                :message "@skip needs a reason: @skip=REASON"}]})

(defn- doc! [dir name payload]
  (spit (str (fs/path dir name)) (html/build-document payload)))

(defn- generate-pages!
  "One page per verdict status plus the renderer's edge arms:
   unknown-status fallback, empty run, planning failure (real seam,
   grammar hint included), and the invocation TOC carrying all five
   statuses — the exact surface the t86d rewrite touched."
  [dir]
  (doc! dir "passed.html"
        {:run-ctx run-ctx :scenarios [(scen-pass)] :diagnostics nil
         :summary {:run-id "r-1" :exit-code 0 :status :passed
                   :counts {:passed 1 :failed 0 :pending 0 :skipped 0}}})
  (doc! dir "failed.html"
        {:run-ctx run-ctx :scenarios [(scen-pass) (scen-fail)] :diagnostics nil
         :summary {:run-id "r-1" :exit-code 1 :status :failed
                   :counts {:passed 1 :failed 1 :pending 0 :skipped 0}}})
  ;; sl-ne6x: the assertion-classed throw beside the unclassified one.
  (doc! dir "failed-assertion.html"
        {:run-ctx run-ctx :scenarios [(scen-pass) (scen-fail-assertion)] :diagnostics nil
         :summary {:run-id "r-1" :exit-code 1 :status :failed
                   :counts {:passed 1 :failed 1 :pending 0 :skipped 0}}})
  ;; sl-54jn: a scenario :error (the harness family) — the one row that
  ;; says ERROR; a :failed scenario never does, however its step failed.
  (doc! dir "errored.html"
        {:run-ctx run-ctx
         :scenarios [(scen-pass)
                     (assoc (scen-fail) :status :error
                            :error {:type :hook/before-failed :message "hook blew up"
                                    :hook "seed"})]
         :diagnostics nil
         :summary {:run-id "r-1" :exit-code 4 :status :degraded
                   :counts {:passed 1 :failed 0 :pending 0 :skipped 0 :error 1}}})
  (doc! dir "degraded.html"
        {:run-ctx run-ctx :scenarios [(scen-pass) (scen-pend)] :diagnostics nil
         :summary {:run-id "r-1" :exit-code 4 :status :degraded
                   :counts {:passed 1 :failed 0 :pending 1 :skipped 0}}})
  (doc! dir "crashed.html"
        {:run-ctx run-ctx :scenarios [(scen-pass)] :diagnostics nil
         :summary {:run-id "r-1" :exit-code 3 :status :crashed
                   :counts {:passed 1 :failed 0 :pending 0 :skipped 0}}})
  ;; sl-ktzu (Warden A32 b): a double in a step's data prints ##NaN or
  ;; ##Inf; the reader took them for a tag and the page was empty.
  (doc! dir "nan.html"
        {:run-ctx run-ctx
         :scenarios [(scenario {:name "nan" :feature "F" :status :failed
                                :steps [(step :then "a ratio" :failed
                                              (assoc exc :data {:ratio ##NaN :hi ##Inf :lo ##-Inf}))]})]
         :diagnostics nil
         :summary {:run-id "r-1" :exit-code 1 :status :failed
                   :counts {:passed 0 :failed 1 :pending 0 :skipped 0}}})
  ;; sl-ktzu: an island the reader cannot parse draws an error, never a
  ;; blank page (render() has a catch).
  (spit (str (fs/path dir "unreadable-island.html"))
        (str/replace (html/build-document
                      {:run-ctx run-ctx :scenarios [(scen-pass)] :diagnostics nil
                       :summary {:run-id "r-1" :exit-code 0 :status :passed
                                 :counts {:passed 1 :failed 0 :pending 0 :skipped 0}}})
                     ":run-id \"r-1\"" ":run-id \"r-1\" #{"))
  ;; sl-jgnx (c): the crash line reads :also-crashed and names what
  ;; finished before the crash but was never reported.
  (doc! dir "crashed-also.html"
        {:run-ctx run-ctx :scenarios [(scen-pass)] :diagnostics nil
         :summary {:run-id "r-1" :exit-code 3 :status :crashed
                   :counts {:passed 1 :failed 0 :pending 0 :skipped 0}
                   :crash {:exception-class "java.lang.IllegalStateException" :message "first"
                           :run-id "r-1" :not-started 0
                           :also-crashed [{:exception-class "java.lang.RuntimeException" :message "second"
                                           :scenario {:name "Other" :source-file "/proj/features/x.feature" :line 9}}]}}})
  (doc! dir "crashed-unreported.html"
        {:run-ctx run-ctx :scenarios [(scen-pass)] :diagnostics nil
         :summary {:run-id "r-1" :exit-code 3 :status :crashed
                   :counts {:passed 1 :failed 0 :pending 0 :skipped 0}
                   :crash {:exception-class "E" :message "x" :run-id "r-1" :not-started 0
                           :completed-unreported [{:scenario {:name "Red" :source-file "/proj/features/x.feature" :line 4}
                                                   :status :failed}]}}})
  (doc! dir "unknown-status.html"
        {:run-ctx run-ctx :scenarios [(scen-pass)] :diagnostics nil
         :summary {:run-id "r-1" :exit-code 7 :status :weird}})
  ;; sl-78u4 (Warden W10): the :halted record renders as one header line.
  (doc! dir "halted.html"
        {:run-ctx run-ctx :scenarios [(scen-pass) (scen-fail)] :diagnostics nil
         :summary {:run-id "r-1" :exit-code 4 :status :degraded
                   :halted {:after-scenario 1 :scenario "p"}
                   :counts {:passed 1 :failed 0 :pending 0 :skipped 1 :unobserved 1}}})
  ;; sl-617t: the abort record in the same slot, with a held scenario.
  (doc! dir "aborted.html"
        {:run-ctx run-ctx
         :scenarios [(scen-pass)
                     (assoc (scen-pass) :status :skipped
                            :held {:reason :aborted :after-step 1})]
         :diagnostics nil
         :summary {:run-id "r-1" :exit-code 4 :status :degraded
                   :halted {:reason :aborted :after-scenario 1}
                   :counts {:passed 1 :failed 0 :pending 0 :skipped 0 :held 1}}})
  ;; sl-j2c3: the three warning kinds the diagnostics map carries, on a
  ;; PASSING run (a lint never changes the verdict) and beside a planning
  ;; error. Shapes as the run attaches them: a config lint with its
  ;; :def-site, a glossary lint with its :path, a tag lint with neither.
  (doc! dir "passed-with-warnings.html"
        {:run-ctx run-ctx :scenarios [(scen-pass)]
         :diagnostics warnings-diagnostics
         :summary {:run-id "r-1" :exit-code 0 :status :passed
                   :counts {:passed 1 :failed 0 :pending 0 :skipped 0}}})
  (doc! dir "passed-config-warning-only.html"
        {:run-ctx run-ctx :scenarios [(scen-pass)]
         :diagnostics (select-keys warnings-diagnostics [:config-lints])
         :summary {:run-id "r-1" :exit-code 0 :status :passed
                   :counts {:passed 1 :failed 0 :pending 0 :skipped 0}}})
  (html/write-planning-failure!
   (str (fs/path dir "planning-failed-with-warning.html")) run-ctx
   (assoc (select-keys warnings-diagnostics [:config-lints])
          :errors [{:type :config/unknown-interface-key :message "Interface :web has unknown key"}])
   {:run-id "r-3" :exit-code 2 :status :planning-failed
    :counts {:total-issues 1}})
  ;; sl-nh14: a derived-denials section whose two subject types share a
  ;; local name — the renderer must keep their namespaces apart
  (doc! dir "matrix-namespaced.html"
        {:run-ctx run-ctx :scenarios [(scen-pass)] :diagnostics nil
         :summary {:run-id "r-1" :exit-code 1 :status :failed :scenario-exit-code 0
                   :counts {:passed 1 :failed 0 :pending 0 :skipped 0}
                   :matrix {:status :ran :group "app" :reason nil
                            :bounds {:unmeasured [] :regions-no-door []}
                            :sessions [{:subject :shop/admin :interface :web :status :provisioned :login {:kind :anonymous :ms 1}}
                                       {:subject :blog/admin :interface :web :status :provisioned :login {:kind :anonymous :ms 1}}]
                            :pages [{:page "Admin" :recognition :landmark :any? false :allowed []
                                     :denied [{:subject :shop/admin :expected :denied/redirect :interface :web}
                                              {:subject :blog/admin :expected :denied/redirect :interface :web}]}]
                            :controls []
                            :checks [{:check :denial :page "Admin" :subject :shop/admin :interface :web :expected :denied/redirect
                                      :expected-from :default :expected-at 2 :door "/admin"
                                      :seen {:outcome :named :answer :denied/redirect :first-seen-ms 0 :settled-ms 500}
                                      :verdict :match}
                                     {:check :denial :page "Admin" :subject :blog/admin :interface :web :expected :denied/redirect
                                      :expected-from :default :expected-at 2 :door "/admin"
                                      :seen {:outcome :named :answer :let-in :grade :landmark :first-seen-ms 0 :settled-ms 500}
                                      :verdict :escalation}]
                            :result {:exit-code 1 :page-denials {:of 2 :demonstrated 1 :vacuous 0}}}}})
  ;; sl-pr19: a ran matrix with gaps known before the run — each drawn
  ;; under the summary in the console's words
  (doc! dir "matrix-gaps.html"
        {:run-ctx run-ctx :scenarios [(scen-pass)] :diagnostics nil
         :summary {:run-id "r-1" :exit-code 0 :status :passed :scenario-exit-code 0
                   :counts {:passed 1 :failed 0 :pending 0 :skipped 0}
                   :matrix {:status :ran :group "app" :reason nil
                            :bounds {:unmeasured [] :regions-no-door []}
                            :sessions [{:subject :reviewer :interface :web :status :unprovisionable
                                        :unprovisionable {:kind :costume-layer}}]
                            :pages [] :controls [] :checks []
                            :gaps gap-fixtures
                            :result {:exit-code 0 :page-denials {:of 3 :demonstrated 0 :vacuous 0 :not-run 3}
                                     :failures {:escalation 0 :broken-entitlement 0 :class-mismatch 0
                                                :unclassified 0 :unobserved 0}
                                     :unprovisioned 0 :unprovisionable 1}}}})
  (doc! dir "matrix-g58b.html"
        {:run-ctx run-ctx :scenarios [(scen-pass)] :diagnostics nil
         :summary {:run-id "r-1" :exit-code 4 :status :failed :scenario-exit-code 0
                   :counts {:passed 1 :failed 0 :pending 0 :skipped 0}
                   :matrix g58b-matrix}})
  (doc! dir "empty.html"
        {:run-ctx run-ctx :scenarios [] :diagnostics nil
         :summary {:run-id "r-1" :exit-code 0 :status :passed
                   :counts {:passed 0 :failed 0 :pending 0 :skipped 0}}})
  (html/write-planning-failure!
   (str (fs/path dir "planning-failed.html")) run-ctx
   {:undefined [{:status :undefined
                 :step {:step/text "the gateway degrades, the client retries."
                        :step/location {:line 4 :column 5}}
                 :source-file "/proj/features/broken.feature"
                 :hint {:type :grammar/prose-as-step
                        :suggestion "This line reads like description prose."}}]
    :errors [{:type :hooks/unknown-name :message "Unknown hook name(s): [nope]"}]
    :counts {:undefined-count 1 :total-issues 2}}
   {:run-id "r-2" :exit-code 2 :status :planning-failed
    :counts {:undefined-count 1 :total-issues 2}})
  (html/write-invocation-toc!
   nil (str (fs/path dir "toc.html"))
   {:run-ctx {:run-id "r-1" :project-name "proj" :version "0.5.5"
              :started-at "2026-08-23T23:00:00"}
    :toc {:groups [{:label "alpha" :path "alpha/report.html" :exit-code 0 :status :passed
                    :counts {:passed 2 :failed 0 :pending 0 :skipped 0}}
                   {:label "beta" :path "beta/report.html" :exit-code 1 :status :failed
                    :counts {:passed 1 :failed 1 :pending 0 :skipped 0}}
                   {:label "gamma" :exit-code 2 :status :planning-failed}
                   {:label "delta" :path "delta/report.html" :exit-code 4 :status :degraded
                    :counts {:passed 1 :failed 0 :pending 1 :skipped 0}}
                   {:label "eps" :exit-code 3 :status :crashed}
                   ;; sl-78u4: a :run-scope-halt-skipped group — no exit code.
                   {:label "zeta" :status :skipped}]}
    :summary {:run-id "r-1" :exit-code 4 :status :degraded
              :halted {:after-scenario 2 :scenario "d2" :group/label "delta"}}})
  ;; sl-gv9l (a): the matrix's group never reached its scenarios — the
  ;; contents page draws the derived-denials not-run line
  (html/write-invocation-toc!
   nil (str (fs/path dir "toc-not-run.html"))
   {:run-ctx {:run-id "r-3" :project-name "proj" :version "0.5.8"
              :started-at "2026-11-24T23:00:00"}
    :toc {:groups [{:label "first" :exit-code 4 :status :degraded}
                   {:label "app" :status :skipped}]}
    :summary {:run-id "r-3" :exit-code 4 :status :degraded
              :matrix {:status :not-run :group "app" :reason :group-skipped
                       :text "setup group \"app\" was skipped before it started — nothing demonstrated, nothing counted"}}}))

;; ---------------------------------------------------------------------------
;; the smoke
;; ---------------------------------------------------------------------------

(defn- node-available? []
  (let [r (sh-safe "node" "--version")]
    (and r (zero? (:exit r)))))

(defn- deps-ready?
  "node_modules present, or one `npm ci` away (lockfile-pinned fetch)."
  []
  (or (fs/exists? (fs/path smoke-dir "node_modules" "jsdom"))
      (let [r (sh-safe "npm" "ci" "--no-audit" "--no-fund" :dir smoke-dir)]
        (and r (zero? (:exit r))))))

(deftest report-renderer-executes-clean-for-every-status
  (cond
    (not (node-available?))
    (do (println "report smoke SKIPPED: node not on PATH — the renderer gate did not run")
        (is true "skipped: node absent"))

    (not (deps-ready?))
    (do (println "report smoke SKIPPED LOUDLY: npm ci failed (first run needs the"
                 "network to fetch the lockfile-pinned jsdom) — the renderer gate"
                 "did not run")
        (is true "skipped: jsdom fetch failed"))

    :else
    (testing "every verdict status renders a non-empty #app with zero errors"
      (let [dir (str (fs/create-temp-dir {:prefix "report-smoke"}))]
        (try
          (generate-pages! dir)
          (let [{:keys [exit out err]}
                (shell/sh "node" (str (fs/absolutize (fs/path smoke-dir "smoke.js"))) dir)
                header-of (fn [page]
                            (->> (str/split-lines out)
                                 (drop-while #(not (str/includes? % page)))
                                 second
                                 str))
                ;; the `rows:` line the harness prints under a page — each
                ;; scenario row's class, status word and step status words.
                rows-of (fn [page]
                          (->> (str/split-lines out)
                               (drop-while #(not (str/includes? % page)))
                               rest
                               (take-while #(str/starts-with? % "      "))
                               (filter #(str/starts-with? % "      rows:"))
                               first
                               str))
                ;; the `warnings:` line (sl-j2c3): the Warnings section's
                ;; title, kind headings and lines, as rendered.
                warnings-of (fn [page]
                              (->> (str/split-lines out)
                                   (drop-while #(not (str/includes? % (str " " page ":"))))
                                   rest
                                   (take-while #(str/starts-with? % "      "))
                                   (filter #(str/starts-with? % "      warnings:"))
                                   first
                                   str))]
            (is (zero? exit)
                (str "report renderer smoke failed — a shipped report page "
                     "renders empty or errors at runtime (the t86d class):\n"
                     out "\n" err))
            (testing "sl-78u4 (Warden W10): the :halted record is a header
                      line on the run page AND the invocation TOC (the smoke
                      harness prints each page's rendered header text)"
              (is (str/includes?
                   (header-of "halted.html")
                   "halted after scenario 1 (p): observation failure"))
              (is (str/includes?
                   (header-of "toc.html")
                   "halted after scenario 2 (d2): observation failure — in group delta")))
            (testing "sl-jgnx (c): the crash line names every later crash and what finished unreported"
              (let [h (header-of "crashed-also.html")]
                (is (str/includes? h "also crashed: Other (features/x.feature:9) — java.lang.RuntimeException: second") h))
              (let [h (header-of "crashed-unreported.html")]
                (is (str/includes? h "finished before the crash: Red (features/x.feature:4), failed") h)))
            (testing "sl-gv9l (a): a contents page draws the not-run line"
              (let [m (->> (str/split-lines out)
                           (drop-while #(not (str/includes? % " toc-not-run.html:")))
                           rest
                           (take-while #(str/starts-with? % "      "))
                           (filter #(str/starts-with? % "      matrix-note:"))
                           first
                           str)]
                (is (str/includes? m "Derived denials") m)
                (is (str/includes? m "not run") m)
                (is (str/includes? m "setup group \"app\" was skipped before it started") m)))
            (testing "sl-ktzu: ##NaN in a step's data draws the page and its row"
              (is (str/includes? (rows-of "nan.html") "scenario st-failed red:\"FAILED\"[FAILED]")
                  (rows-of "nan.html")))
            (testing "sl-617t: the abort record renders in the same header
                      slot with the held count"
              (is (str/includes?
                   (header-of "aborted.html")
                   "aborted after scenario 1: 1 scenario(s) held")))
            (testing "sl-ne6x/sl-54jn: the RENDERED verdict words — every row says
                      the scenario verdict: an :assertion throw AND an unclassified
                      throw are FAILED on the scenario row and the step row; only a
                      scenario :error says ERROR"
              (is (str/includes? (rows-of "failed-assertion.html")
                                 "scenario st-failed red:\"FAILED\"[PASSED,FAILED,SKIPPED]")
                  (rows-of "failed-assertion.html"))
              (is (str/includes? (rows-of "failed.html")
                                 "scenario st-failed red:\"FAILED\"[PASSED,FAILED,SKIPPED]")
                  (rows-of "failed.html"))
              (is (str/includes? (rows-of "errored.html")
                                 "scenario st-error red:\"ERROR\"[PASSED,FAILED,SKIPPED]")
                  (rows-of "errored.html")))
            (testing "sl-pr19: the report draws each known gap in the console's words"
              (let [g (->> (str/split-lines out)
                           (drop-while #(not (str/includes? % " matrix-gaps.html:")))
                           rest
                           (take-while #(str/starts-with? % "      "))
                           (filter #(str/starts-with? % "      gaps:"))
                           first
                           str)]
                (is (= (str "      gaps: " (str/join " | " (map plan-view/gap-text gap-fixtures))) g) g)))
            (testing "sl-g58b: the grid shows everything the console and JUnit show"
              (let [line-of (fn [page label]
                              (->> (str/split-lines out)
                                   (drop-while #(not (str/includes? % (str " " page ":"))))
                                   rest
                                   (take-while #(str/starts-with? % "      "))
                                   (filter #(str/starts-with? % (str "      " label ":")))
                                   first
                                   str))
                    grid (line-of "matrix-g58b.html" "grid")
                    sessions (line-of "matrix-g58b.html" "sessions")]
                (is (record/valid? g58b-matrix) (record/explain g58b-matrix))
                (testing "(a) a hand-written control row has a grid row, its escalation in its cell"
                  (is (re-find #"Nav\.dashboard-link=\[mx-fail\{shown — ESCALATION[^}]*\} / - / -\]" grid) grid))
                (testing "(b) the closing revisit is drawn: a session lost at its last proving page is red"
                  (is (re-find #"Dashboard[^=]*=\[.*? / mx-match\{let in[^}]*\}\+mx-fail\{refused · redirect — BROKEN ENTITLEMENT[^}]*proves last, again[^}]*\}" grid) grid))
                (testing "(c) a matching refusal's flash is shown"
                  (is (re-find #"mx-match\{refused · redirect[^}]*the page's landmark was showing to guest at 0\.0 s; the refusal was first seen at 0\.4 s" grid) grid))
                (testing "(d) a browser that could not start says so"
                  (is (str/includes? sessions "visitor UNOBSERVED (the browser could not be started; degrades the run, exit 4)") sessions)
                  (is (not (str/includes? sessions "the app never answered")) sessions))))
            (testing "sl-nh14: the rendered matrix keeps a subject type's namespace"
              (let [m (->> (str/split-lines out)
                           (drop-while #(not (str/includes? % " matrix-namespaced.html:")))
                           rest
                           (take-while #(str/starts-with? % "      "))
                           (filter #(str/starts-with? % "      matrix:"))
                           first
                           str)]
                (is (str/includes? m "shop/admin") m)
                (is (str/includes? m "blog/admin") m)))
            (testing "sl-j2c3 (parity rule 4): the report draws the run's
                      warnings — config, glossary and tag lints, grouped by
                      kind under one count, each with its file where the
                      lint names one, on a PASSING run"
              (is (= (str "      warnings: h2:\"Warnings (3)\""
                          " | h3:\"Config\""
                          " | li:\"Unknown top-level config key :runer (sl/shiftlefter.edn)\""
                          " | h3:\"Glossary\""
                          " | li:\"Glossary file carries :override-defaults, which is not supported (sl/glossary/verbs.edn)\""
                          " | h3:\"Tags\""
                          " | li:\"@skip needs a reason: @skip=REASON\"")
                     (warnings-of "passed-with-warnings.html")))
              (is (= (str "      warnings: h2:\"Warnings (1)\" | h3:\"Config\""
                          " | li:\"Unknown top-level config key :runer (sl/shiftlefter.edn)\"")
                     (warnings-of "passed-config-warning-only.html"))
                  "a kind with no lints draws no heading")
              (is (str/includes? (warnings-of "planning-failed-with-warning.html")
                                 "h2:\"Warnings (1)\"")
                  "a planning-failed report carries them beside its errors")
              (is (= "" (warnings-of "passed.html"))
                  "no lints, no section")))
          (finally
            (fs/delete-tree dir)))))))
