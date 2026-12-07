(ns shiftlefter.denials.result-view
  "The derived-denials RUN RESULT as console text (sl-5ns1; R8: the bounds
   first, then anything that counts), read off THE RECORD — the `:matrix`
   section `denials.record/section` builds (sl-beaw, S23) — so the console
   block, the HTML section and the JUnit suite cannot disagree. Printed on
   stderr after the ordinary run summary — the stream the summary itself
   uses.

   Order: header (naming the setup group the matrix ran inside) → the
   plan's bounds → the sessions and how each logged in or did not → one
   line per check in session order with what was seen and the verdict (a
   vacuous match says so; a failing result of an unproven session keeps
   its verdict with the caveat) → the unclassified visits, each in one of
   S12's two shapes → the summary with the headline ratio: page denials
   demonstrated N of M, K vacuous (who and why), control checks apart
   (Tower's pin P4), the allowed checks, the failures by kind, the
   unprovisioned and unprovisionable counts, the settle time. A type with
   no proving page never gets here: it is a planning error (S13 amended).
   A `:skipped`, `:not-run` or `:aborted` record is its header and one
   sentence.

   Pure: `lines` returns strings."
  (:require [clojure.string :as str]
            [shiftlefter.denials.plan-view :as plan-view]
            [shiftlefter.denials.record :as record]
            [shiftlefter.denials.settle :as settle]
            [shiftlefter.denials.verdict :as verdict]))

(defn header [group]
  (if group
    (str "derived denials (run, inside setup group " (pr-str group) "):")
    "derived denials (run):"))

(defn not-run-lines
  "P3(b): the matrix did not run because the group it belongs to never
   started — the record's own sentence under the header."
  [{:keys [group text]}]
  [(header group)
   (str "  NOT RUN: " text)])

(def skipped-line
  "The one console line of a `--skip-denials` run."
  (str "derived denials: " record/skipped-text))

(def bounds-entries
  "`[[name text] …]` — the bounds for a key/value surface (JUnit properties)."
  plan-view/bounds-entries)

(defn vacuity-words
  "The report's words for a vacuity reason."
  [reason]
  (get verdict/vacuity-text reason (name reason)))

(defn- pad [s n]
  (let [s (str s)]
    (if (>= (count s) n) s (str s (apply str (repeat (- n (count s)) \space))))))

(defn- seconds [ms] (when ms (format "%.1f s" (/ ms 1000.0))))

(defn- on-instance [subject interface interfaces]
  (if (> (count interfaces) 1)
    (str (verdict/type-text subject) " on " (verdict/type-text interface))
    (verdict/type-text subject)))

(defn- at-text [{:keys [page control subject]}]
  (str (or control page) " · " (verdict/type-text subject)))

(defn persona-wears-said
  "sl-d7ob (b): why a type whose login recipe acts as a persona that wears a
   costume is unprovisionable — the words the record's row and the dry
   run's warning share."
  [persona costume]
  (str ":wears layer — " plan-view/costume-arrives ": the login recipe acts as " (pr-str persona)
       ", who wears " (pr-str costume) ", and the matrix opens only fresh browsers"))

(defn driver-text
  "sl-7h2d: one WebDriver session's ChromeDriver at an abort, in words:
   `ChromeDriver on port 51234 (pid 4242) still running` / `… not running`."
  [{:keys [driver-port driver-pid driver-alive?]}]
  (str "ChromeDriver on port " (or driver-port "?")
       (when driver-pid (str " (pid " driver-pid ")"))
       (case driver-alive? true " still running" false " not running" "")))

(defn login-result-text
  "How a session ended, in words — the console's session column and the
   JUnit login case's message."
  [{:keys [status login unprovisioned unprovisionable aborted]}]
  (case status
    :planned "planned"
    :provisioned (case (:kind login)
                   :anonymous (str "anonymous browser (" (seconds (:ms login)) ")")
                   :macro (str "logged in by " (pr-str (:recipe login)) " (" (seconds (:ms login)) ")")
                   ;; sl-tf6n: a project function as the recipe
                   :fn (str "logged in by fn " (:recipe login) " (" (seconds (:ms login)) ")")
                   (pr-str login))
    :unprovisioned (str (cond
                          ;; sl-jbuz: the browser itself never started
                          (= :launch (:stage unprovisioned))
                          "UNOBSERVED (the browser could not be started; degrades the run, exit 4): "
                          ;; sl-c809 pin P2: the app never answered the login —
                          ;; not a wrong password, nothing about the app
                          (= :observation (:class unprovisioned))
                          "UNOBSERVED (the app never answered the login; degrades the run, exit 4): "
                          :else "UNPROVISIONED (fails the run): ")
                        (when-let [r (:recipe unprovisioned)] (str (pr-str r) " "))
                        (when-let [s (:step unprovisioned)] (str "failed at " (pr-str s) " — "))
                        (:error unprovisioned))
    :unprovisionable (str "unprovisionable ("
                          (case (:kind unprovisionable)
                            ;; sl-pr19: the release the layer arrives in, named
                            :costume (str ":auth :costume — " plan-view/costume-arrives)
                            :costume-layer (if-let [p (:persona unprovisionable)]
                                             ;; sl-d7ob (b): the recipe's persona wears one
                                             (persona-wears-said p (:wears unprovisionable))
                                             (str ":wears layer — " plan-view/costume-arrives))
                            "no login declared")
                          ")")
    :aborted (str "ABORTED (degrades the run, exit 4): " (:class aborted) ": " (:error aborted)
                  (when-let [at (:at aborted)] (str " — at " (at-text at)))
                  (when-let [f (record/first-shiftlefter-frame (:frames aborted))]
                    (str " — in " (record/frame-text f)))
                  ;; sl-7h2d: the session's own ChromeDriver at the abort
                  (when-let [ds (seq (:drivers aborted))]
                    (str " — " (str/join "; " (map driver-text ds)))))
    (pr-str status)))

(defn session-lines [sessions]
  (into ["  sessions (type · instance · result):"]
        (if (empty? sessions)
          ["    none"]
          (let [inst-name #(if % (verdict/type-text %) "—")
                w-type (apply max 8 (map #(count (verdict/type-text (:subject %))) sessions))
                w-inst (apply max 8 (map #(count (inst-name (:interface %))) sessions))]
            (for [{:keys [subject interface] :as s} sessions]
              (str "    " (pad (verdict/type-text subject) w-type) "  " (pad (inst-name interface) w-inst) "  "
                   (login-result-text s)))))))

(defn- expected-text [expected]
  (if (set? expected)
    (str "#{" (str/join " " (map pr-str (sort-by str expected))) "}")
    (pr-str expected)))

(defn flash-text
  "sl-3z0k: the clause a refusal gains when its page was let in at an
   earlier look — what was seen, in Tower's words (11-20 19:41), never how
   long: `; the page's landmark was showing to guest at 0.0 s; the refusal
   was first seen at 0.4 s`. Empty when nothing was seen."
  [{:keys [seen subject]}]
  (when-let [{:keys [landmark-seen-at refusal-first-seen-at]} (:flash seen)]
    (str "; the page's landmark was showing to " (verdict/type-text subject)
         " at " (seconds landmark-seen-at)
         "; the refusal was first seen at " (seconds refusal-first-seen-at))))

(defn- watched
  "How long a control was looked for: a refused control is WATCHED that long
   after its page settled (sl-20ek, the quiet period); a shown check that
   never saw it LOOKED that long."
  [{:keys [expected]} w]
  (if (= :present expected)
    (str ", looked " (seconds w))
    (str ", watched " (seconds w) " after settle")))

(defn seen-text
  "What the browser showed, in words. `check` is a record check."
  [{:keys [seen] :as check}]
  (let [{:keys [outcome answer grade first-seen-ms settled-ms on-page text]} seen]
    (case outcome
      :unobserved (str "UNOBSERVED: " (:error seen))
      :unclassified (case (get-in seen [:unclassified :reason])
                      ;; sl-jmks: a landmark or control that matched two elements
                      :ambiguous-element
                      (str "ambiguous: " (get-in seen [:unclassified :text])
                           (when on-page (str " (on " on-page ")")))
                      ;; sl-b2fz: a look that failed, never read as absent
                      :observation-failed
                      (str "look failed: " (get-in seen [:unclassified :text])
                           (when on-page (str " (on " on-page ")")))
                      ;; sl-t7l1: the page was gone at the group's last look
                      :page-lost
                      (str "page lost: " (get-in seen [:unclassified :text]))
                      ;; sl-i5a2: the page's landmark and an in-page refusal, both showing
                      :landmark-and-refusal
                      (str "landmark and refusal: " (get-in seen [:unclassified :text])
                           (when on-page (str " (on " on-page ")")))
                      (str "unclassified after " (seconds (:elapsed-ms seen))
                           (when on-page (str " (on " on-page ")"))))
      :not-reached (or text "not reached")
      :named
      (if (record/control-check? check)
        (str (case answer
               ;; S16 with pin P1: a shown control seen disabled reads as
               ;; what it is — shown, and disabled
               :disabled (if (= :present (:expected check)) "shown, disabled" "disabled")
               (name answer))
             " (on " on-page
             (cond
               ;; a disabled control: when it was first seen rendered, and
               ;; how long the look held
               (= :disabled answer)
               (str (when-let [v (:visible-after-ms seen)] (str ", rendered at " (seconds v)))
                    (when-let [w (:window-ms seen)] (watched check w)))
               (:visible-after-ms seen)
               (str ", visible after " (seconds (:visible-after-ms seen)))
               :else
               (when-let [w (:window-ms seen)] (watched check w)))
             ")")
        (str (if (= :let-in answer)
               (str "let in (" (name (or grade :address-only)) ")")
               (str "refused " (pr-str answer)))
             " at " (seconds first-seen-ms) ", settled " (seconds settled-ms)
             (flash-text check)))
      (pr-str seen))))

(def nobody-let-in-text
  "S22's label (Chair, 11-15 14:48), verbatim on every surface: an empty
   allowed set is a claim about an ADDRESS, not a page — no declared type
   was ever let in, so only the refusal was seen."
  "only the refusal was seen: no user type is let in here")

(defn verdict-word
  "`match`, or the failing verdict in capitals."
  [verdict]
  (case verdict
    :match "match"
    :escalation "ESCALATION"
    :broken-entitlement "BROKEN ENTITLEMENT"
    :class-mismatch "CLASS MISMATCH"
    :unclassified "UNCLASSIFIED"
    :unobserved "UNOBSERVED"
    :not-reached "not reached"
    (name verdict)))

(defn verdict-text
  "`match`, or the failing verdict in capitals; a vacuous match adds
   `· VACUOUS (why)`, a failing result of an unproven session keeps its
   verdict and adds the caveat `(why)` (S13 as amended); an absent control
   says whether a shown check vouched for it (`(corroborated by member)` /
   `(not corroborated)`, sl-ilq3)."
  [{:keys [verdict vacuous caveat corroborated not-corroborated nobody-let-in]}]
  (str (verdict-word verdict)
       (when vacuous (str " · VACUOUS (" (get verdict/vacuity-text vacuous (name vacuous)) ")"))
       (when caveat (str " (" (get verdict/vacuity-text caveat (name caveat)) ")"))
       (when corroborated (str " (corroborated by " (str/join ", " (map verdict/type-text (:by corroborated))) ")"))
       (when (and not-corroborated (not vacuous)) " (not corroborated)")
       ;; S22 (sl-tf6n): the ruled label, verbatim
       (when nobody-let-in (str " (" nobody-let-in-text ")"))))

(defn- proves-text [{:keys [proves revisit]}]
  (case proves
    :first "  [proves first]"
    :last (if revisit "  [proves last, again]" "  [proves last]")
    ""))

(defn check-lines [checks]
  (into ["  checks (page/element · subject · expected · seen · verdict), in session order:"]
        (if (empty? checks)
          ["    none"]
          (for [{:keys [subject expected] :as c} checks]
            (str "    " (pad (record/subject-of c) 16) " "
                 (pad (verdict/type-text subject) 8) " "
                 (pad (expected-text expected) 17) " "
                 (seen-text c) " → " (verdict-text c) (proves-text c))))))

(defn unclassified-lines
  "One line per unclassified visit, in S12's two shapes."
  [checks]
  (let [us (filter #(= :unclassified (get-in % [:seen :outcome])) checks)]
    (when (seq us)
      (into ["  unclassified:"]
            (for [{:keys [subject page seen] :as c} us]
              (str "    " (record/subject-of c) " · " (verdict/type-text subject) " — "
                   (settle/unclassified-text (:unclassified seen) (or (:on-page seen) page))))))))

(defn vacuity-entry-text
  "One `:vacuous-by` entry in words (without the subject): the reason, and
   — S21 (sl-tf6n) — for a lost session where the loss fell and what was
   checked in between; for a disabled control nobody saw enabled (pin
   P2), which control."
  [{:keys [reason proved-at failed-at since control]}]
  (cond
    (and (= :nobody-saw-it-enabled reason) control)
    (str "no allowed user saw " control " enabled")

    (and (= :session-lost reason) proved-at)
    (str (vacuity-words reason)
         " — somewhere after " proved-at " [proved] and before " failed-at " [failed]; checked since: "
         (if (seq since) (str/join ", " since) "nothing"))

    :else (vacuity-words reason)))

(defn- vacuous-text [vacuous-by interfaces]
  (if (empty? vacuous-by)
    ""
    (str " (" (str/join "; " (for [{:keys [subject interface] :as e} vacuous-by]
                               (str (on-instance subject interface interfaces) ": "
                                    (vacuity-entry-text e))))
         ")")))

(defn not-corroborated-text
  "Why the absences that did not count did not (pins P1/P4, sl-ilq3):
   `no user was shown Nav.newArticle, Nav.settings` and, per control that
   appeared too late for its user, `Nav.settings: looked until 0.5 s
   after the page settled; the control appeared 1.4 s after it for member`."
  [not-corroborated-by]
  (let [nobody (filter #(= :nobody-shown (:reason %)) not-corroborated-by)
        late (filter #(= :late (:reason %)) not-corroborated-by)]
    (str/join "; "
              (concat
               (when (seq nobody)
                 [(str "no user was shown " (str/join ", " (distinct (map :element nobody))))])
               (for [{:keys [element text]} late]
                 (str element ": " text))))))

(defn headline
  "The one-line ratio sentence, off the record's `:result`."
  [{:keys [page-denials control-denials not-corroborated-by controls-shown allowed vacuous-by]} interfaces]
  (str "page denials demonstrated: " (:demonstrated page-denials) " of " (:of page-denials)
       "; " (:vacuous page-denials) " vacuous" (vacuous-text vacuous-by interfaces)
       ;; sl-c809 (R11): a dead app's checks, counted apart from the ratio
       (when (pos? (or (:unobserved page-denials) 0)) (str "; " (:unobserved page-denials) " unobserved"))
       ;; sl-tf6n (C9): the denominator is the plan's; what never ran is named
       (when (pos? (or (:not-run page-denials) 0)) (str "; " (:not-run page-denials) " not run"))
       " · control denials demonstrated: " (:demonstrated control-denials) " of " (:of control-denials)
       (when (pos? (:not-corroborated control-denials))
         (str "; " (:not-corroborated control-denials) " absent, not corroborated ("
              (not-corroborated-text not-corroborated-by) ")"))
       (when (pos? (:present control-denials)) (str "; " (:present control-denials) " PRESENT"))
       (when (pos? (:not-reached control-denials)) (str "; " (:not-reached control-denials) " not reached"))
       (when (pos? (:vacuous control-denials)) (str "; " (:vacuous control-denials) " vacuous"))
       (when (pos? (or (:unobserved control-denials) 0)) (str "; " (:unobserved control-denials) " unobserved"))
       (when (pos? (or (:not-run control-denials) 0)) (str "; " (:not-run control-denials) " not run"))
       " · allowed: " (:let-in allowed) " of " (:of allowed) " let in"
       ;; sl-p2ou: the plan's denominator here too; what never ran is named
       (when (pos? (or (:not-run allowed) 0)) (str "; " (:not-run allowed) " not run"))
       (when (pos? (:of controls-shown))
         (str "; controls shown: " (:shown controls-shown) " of " (:of controls-shown)
              (when (pos? (or (:not-run controls-shown) 0)) (str "; " (:not-run controls-shown) " not run"))))))

(defn failed-line
  "What FAILED, by kind (exit 1): the four failing verdicts and the logins
   the app answered and refused (sl-tf6n: the Chair's label fix — the old
   `failures:` line also listed what was merely not measured)."
  [{:keys [failures unprovisioned logins-unobserved]}]
  (str "failed: escalation " (:escalation failures)
       " · broken entitlement " (:broken-entitlement failures)
       " · class mismatch " (:class-mismatch failures)
       " · unclassified " (:unclassified failures)
       " · logins failed " (- (or unprovisioned 0) (or logins-unobserved 0))))

(defn not-measured-line
  "What was NOT MEASURED (exit 4 when any is non-zero, except
   unprovisionable, which is a count): visits the app never answered,
   logins it never answered, sessions the executor's own throw ended, and
   the types this release cannot log in."
  [{:keys [failures logins-unobserved unprovisionable aborted]}]
  (str "not measured: unobserved " (:unobserved failures)
       " · logins unobserved " (or logins-unobserved 0)
       " · aborted " (or aborted 0)
       " · unprovisionable " unprovisionable))

(defn settle-line
  "The settle time the run used, per instance when they differ."
  [timing]
  (str "settle: " (str/join "/" (distinct (map :settle-ms (vals timing)))) " ms"
       ;; sl-20ek: the quiet period, stated once
       (when-let [q (first (keep :quiet-ms (vals timing)))]
         (str " · a refused control is watched " (seconds q) " after its page settles"))))

(defn summary-lines
  [{:keys [result timing bounds gaps]}]
  (-> [(str "  summary: " (headline result (:interfaces bounds)))
       (str "  " (failed-line result))
       (str "  " (not-measured-line result))]
      ;; sl-pr19: what a known gap cost, in checks, under what was not measured
      (into (plan-view/gap-lines gaps))
      (conj (str "  " (settle-line timing)))))

(defn lines
  "The whole block for one record."
  [{:keys [status group bounds sessions checks text] :as section}]
  (case status
    :skipped [skipped-line]
    :not-run (not-run-lines section)
    :aborted (-> [(header group)]
                 (into (plan-view/bounds-lines bounds))
                 (conj (str "  ABORTED (degrades the run, exit 4): " text)))
    (-> [(header group)]
        (into (plan-view/bounds-lines bounds))
        (into (session-lines sessions))
        (into (check-lines checks))
        (into (or (unclassified-lines checks) []))
        (into (summary-lines section)))))
