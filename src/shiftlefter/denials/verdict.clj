(ns shiftlefter.denials.verdict
  "JUDGING a derived-denials visit and a session's run (sl-5ns1): groom
   ruling R5 (the verdict table), sitting rulings S6 (vacuity by the proving
   pages), S7 (a failed login fails the run), S13 (vacuous never moves the
   exit code by itself; no floor) and R10 (the exit codes).

   Pure. The executor names each visit (`settle`, `observe`) and hands the
   named visit here; this namespace says what it means, what a session's
   results mean together, and what the whole matrix does to the exit code.

   The verdict table (R5), expected vs what was seen:

   | expected        | seen              | verdict               | level |
   |-----------------|-------------------|-----------------------|-------|
   | :allowed        | let in            | :match                | pass  |
   | :allowed        | a refusal         | :broken-entitlement   | FAIL  |
   | class X         | refusal X (∈ set) | :match                | pass  |
   | class X         | refusal Y         | :class-mismatch       | FAIL  |
   | class X         | let in            | :escalation           | FAIL  |
   | any             | unclassified      | :unclassified         | FAIL  |
   | :denied/absent  | absent            | :match                | pass  |
   | :denied/absent  | present           | :escalation           | FAIL  |
   | :present        | present           | :match                | pass  |
   | :present        | absent            | :broken-entitlement   | FAIL  |
   | a control       | page not reached  | :not-reached          | —     |
   | any             | the browser died  | :unobserved           | 4     |

   `:present` is the SHOWN check a control line in `:allowed` derives for
   the types it lists (S18, sl-ilq3). `:not-reached` (S19): the control's
   owning page refused this user, so the control was never looked for —
   said so, counted apart, never a demonstrated denial. `:unobserved`: a
   transport-class throw mid-visit — the razor's \"never answered\" (plan
   call C5); exit 4.

   Corroboration (S18 point 5; Tower's pins P1 and P4 on sl-ilq3): an
   absent control is a DEMONSTRATED control denial only when some type's
   shown check for the same control, on the same instance, matched in the
   same run AND saw it within the window the absence was looked through
   (`corroborate`, run once over every session's results). An absence
   nobody was shown, or one whose user saw the control later than the
   absence looked, stays `absent, not corroborated` with the reason —
   never a failure, never counted as demonstrated.

   Vacuity (S6, S13 as amended 11-14): a logging-in session's denial and
   control checks COUNT only if the session was let into its first proving
   page and its last. Otherwise its MATCHING results are VACUOUS by name —
   a label that explains why they were not counted; never a pass, never
   the reason the run is red (the failed allowed check is). A FAILING
   result is never relabelled: an escalation, class mismatch or
   unclassified result in such a session keeps its verdict and carries the
   CAVEAT that the user was never shown to be logged in. A type with a
   login and no proving page never reaches here — it is a planning error
   (exit 2) before any browser opens.")

(def fail-verdicts
  "The verdicts that fail the run (exit 1) when the check is not vacuous."
  #{:escalation :broken-entitlement :class-mismatch :unclassified})

(defn- expected-set [expected]
  (if (set? expected) expected #{expected}))

(defn- element-answers-for
  "The control answers a refusal expectation accepts: each class's set in
   `accepts` (`observe/element-answers`), `#{:absent}` for a class the map
   does not know — the pre-S16 reading."
  [expected accepts]
  (reduce into #{} (map #(get accepts % #{:absent}) (expected-set expected))))

(defn judge
  "The verdict of one named visit. `check` is the plan's check record
   (`:check :allowed|:denial|:presence`, `:expected`); `named` is the
   executor's record for it: `{:outcome :named :answer a}` where `a` is
   `:let-in`, a refusal class keyword, `:present`, `:disabled` or
   `:absent`; `{:outcome :unclassified}`; `{:outcome :not-reached}`;
   `{:outcome :unobserved}`. `accepts` is `observe/element-answers` — which
   control answers each element class stands for (S16).

   A control (sl-tf6n, S16 with Tower's pins P1 and C3): a SHOWN check
   seen `:present` or `:disabled` is a match — a control disabled for an
   allowed user is ordinary (a Save button on an empty form), and derived
   checks never act (S15), so \"disabled by state\" cannot be told from
   \"wrongly refused\"; seen `:absent` is a broken entitlement. A REFUSAL
   check seen `:present` is an escalation whatever the class; `:absent` or
   `:disabled` is a match when the expected class accepts that answer,
   else a class mismatch (refused the wrong way)."
  ([check named] (judge check named nil))
  ([{:keys [check expected]} {:keys [outcome answer]} accepts]
   (case outcome
     :unobserved :unobserved
     :unclassified :unclassified
     :not-reached :not-reached
     :named
     (if (= :presence check)
       (if (= :present expected)
         (case answer
           (:present :disabled) :match
           :absent :broken-entitlement
           :unclassified)
         (case answer
           :present :escalation
           (:absent :disabled) (if (contains? (element-answers-for expected accepts) answer)
                                 :match
                                 :class-mismatch)
           :unclassified))
       (cond
         (= :allowed expected) (if (= :let-in answer) :match :broken-entitlement)
         (= :let-in answer) :escalation
         (contains? (expected-set expected) answer) :match
         :else :class-mismatch))
     :unclassified)))

(defn type-text
  "sl-nh14 (the Chair, 11-20): a subject type's or an instance's words —
   the keyword without its colon, namespace KEPT (`:shop/admin` →
   \"shop/admin\", `:admin` → \"admin\"), so `:shop/admin` and
   `:blog/admin` never read alike. The one helper every surface uses: the
   console, the dry-run plan, the JUnit names (the HTML report's `kwName`
   keeps the namespace the same way)."
  [kw]
  (if (keyword? kw) (subs (str kw) 1) (str kw)))

(defn- allowed-check? [r] (= :allowed (:check r)))

(defn shown-check?
  "A control's SHOWN check (`:expected :present`) — evidence, like an
   allowed check, not a denial."
  [r]
  (and (= :presence (:check r)) (= :present (:expected r))))

(defn- refusal-control? [r]
  (and (= :presence (:check r)) (not= :present (:expected r))))

(defn vacuity-reason
  "Why one logging-in session's denials do not count, or nil when they do
   (S6): `:never-seen-logged-in` (the opener, `:proves :first`, is not a
   `:match`), `:session-lost` (the closer, `:proves :last`, is not a
   `:match`). An anonymous session (no proof row at all, `:auth :none`) is
   never vacuous: a fresh browser is anonymous by construction. A proof row
   with a `:reason` (no proving page) is a planning error upstream and
   never reaches a run; it reads as nil here."
  [results proof]
  (let [opener (first (filter #(and (allowed-check? %) (= :first (:proves %))) results))
        closer (first (filter #(and (allowed-check? %) (= :last (:proves %))) results))]
    (cond
      (nil? proof) nil
      (and opener (not= :match (:verdict opener))) :never-seen-logged-in
      (and closer (not= :match (:verdict closer))) :session-lost
      :else nil)))

(declare stamp-vacuous)

(defn apply-vacuity
  "When `vacuity-reason` finds one: stamp `:vacuous reason` on the
   session's MATCHING denial and refusal-control results (they came back
   looking fine and do not count), and `:caveat reason` on its failing
   ones (they keep their verdict — a failing result is never relabelled).
   Allowed checks are the evidence and are left alone; so is a matching
   SHOWN check (the control was seen — that stands, and corroborates).
   Unchanged when the session's denials count."
  [results proof]
  (if-let [reason (vacuity-reason results proof)]
    (stamp-vacuous results reason)
    results))

(defn stamp-vacuous
  "`apply-vacuity`'s stamp with the reason given: matching denials and
   refusal controls `:vacuous`, failing results `:caveat`, allowed and shown
   checks untouched. The executor uses it directly with `:session-aborted`
   when a session dies before its proof closes (sl-beaw, Tower's pin P1)."
  [results reason]
  (mapv (fn [r]
          (cond
            (allowed-check? r) r
            (= :match (:verdict r)) (if (shown-check? r) r (assoc r :vacuous reason))
            (contains? fail-verdicts (:verdict r)) (assoc r :caveat reason)
            :else r))
        results))

(defn- seconds [ms] (format "%.1f s" (/ ms 1000.0)))

(defn corroborate
  "Tower's pins P1 and P4 (sl-ilq3): run ONCE over every session's results.
   Each matching refusal-control result that saw the control ABSENT is
   stamped `:corroborated {:by [types]}` when some shown check for the same
   (control, instance) matched — saw the control rendered, enabled or not:
   either proves the locator — within the window the absence looked
   through (`:seen :window-ms`); else `:not-corroborated {:reason
   :nobody-shown}` or `{:reason :late :text \"looked until 0.5 s after the page
   settled; the control appeared 1.4 s after it for member\"}` — both
   times from the page settle (sl-fdv7, the joint poll): a sighting
   vouches when it came no later than the refused look's window ended.

   One that saw the control DISABLED (S16) needs a different witness
   (Tower's pin P2 on sl-tf6n): finding it proves the locator but not that
   the disabling is about WHO is looking — if every allowed type also saw
   it disabled, the denial distinguishes nothing. So it is `:corroborated
   {:by [types]}` when some shown check saw the same control ENABLED
   (`:present`) in this run, any time; else `:vacuous
   :nobody-saw-it-enabled` (a result already vacuous keeps its reason).
   Everything else passes through."
  [results]
  (let [key-of (fn [r] [(get-in r [:cell :element]) (get-in r [:cell :interface])])
        shown-matches (filter #(and (shown-check? %) (= :match (:verdict %))) results)
        rendered (group-by key-of shown-matches)
        enabled (group-by key-of (filter #(= :present (get-in % [:seen :answer])) shown-matches))
        types-of (fn [rs] (vec (distinct (map #(get-in % [:cell :subject]) rs))))]
    (mapv (fn [r]
            (cond
              (not (and (refusal-control? r) (= :match (:verdict r))))
              r

              (= :disabled (get-in r [:seen :answer]))
              (if-let [witnesses (seq (get enabled (key-of r)))]
                (assoc r :corroborated {:by (types-of witnesses)})
                (if (:vacuous r) r (assoc r :vacuous :nobody-saw-it-enabled)))

              :else
              (let [sightings (get rendered (key-of r))
                    window (get-in r [:seen :window-ms])
                    ;; sl-fdv7: both times are from the page settle (the
                    ;; joint poll: every look starts there), so the refused
                    ;; look ENDED at its window
                    looked-until window
                    in-time (filter #(or (nil? looked-until)
                                         (<= (or (get-in % [:seen :visible-after-ms]) 0) looked-until))
                                    sightings)]
                (cond
                  (seq in-time)
                  (assoc r :corroborated {:by (types-of in-time)})

                  (seq sightings)
                  (let [late (first (sort-by #(get-in % [:seen :visible-after-ms]) sightings))]
                    (assoc r :not-corroborated
                           {:reason :late
                            :text (str "looked until " (seconds looked-until)
                                       " after the page settled; the control appeared "
                                       (seconds (get-in late [:seen :visible-after-ms]))
                                       " after it for " (type-text (get-in late [:cell :subject])))}))

                  :else
                  (assoc r :not-corroborated {:reason :nobody-shown})))))
          results)))

(def vacuity-text
  "The report's words for each vacuity reason (S6's table; the abort,
   sl-beaw; the disabled control nobody saw enabled, sl-tf6n pin P2)."
  {:never-seen-logged-in "never seen logged in"
   :session-lost "session lost during the run"
   :session-aborted "session aborted before its proof closed"
   :nobody-saw-it-enabled "no allowed user saw it enabled"})

(defn- counts-by [results]
  (frequencies (map :verdict results)))

(declare unobserved-login?)

(defn- cell-subject [r] (get-in r [:cell :subject]))
(defn- cell-interface [r] (get-in r [:cell :interface]))
(defn- cell-name [r] (or (get-in r [:cell :element]) (get-in r [:cell :region])))

(defn- lost-bracket
  "S21 (sl-tf6n, call C6): for a `:session-lost` session, where the loss
   fell — `:proved-at` the opener's page, `:failed-at` the closer's, and
   `:since` the pages and controls checked between them, in order — so a
   reader can see what an app that logs out on refusal would have spoiled."
  [results subject interface]
  (let [mine (vec (filter #(and (= subject (cell-subject %)) (= interface (cell-interface %))) results))
        index-of (fn [mark] (first (keep-indexed (fn [i r] (when (= mark (:proves r)) i)) mine)))
        open (index-of :first)
        close (index-of :last)]
    (when (and open close (< open close))
      {:proved-at (cell-name (nth mine open))
       :failed-at (cell-name (nth mine close))
       :since (vec (distinct (map cell-name (subvec mine (inc open) close))))})))

(defn summary
  "The matrix result's numbers (Tower's pin P4 on sl-5ns1: page denials
   and control denials are two numbers, never one; P1 on sl-ilq3: a
   control denial is demonstrated only when corroborated).

   `results` are every session's judged results (vacuity applied,
   corroborated, the revisit records included — they are judged but
   outside the allowed count, plan call C4); `sessions` the executor's
   session rows (`:status :provisioned|:unprovisioned|:unprovisionable`);
   `planned` (sl-tf6n, call C9) `{:denials n :controls n :allowed n :shown n}`
   — the PLAN's counts, so each ratio's `:of` is the same number on every
   run (the two evidence ratios too, sl-p2ou) and the
   checks whose session never ran are `:not-run`, named. Without it (the
   direct callers) the denominators are the results'."
  ([results sessions] (summary results sessions nil))
  ([results sessions planned]
   (let [counted (remove :revisit results)
         live (remove :vacuous results)
         denials (filter #(= :denial (:check %)) counted)
         controls (filter refusal-control? counted)
         shown (filter shown-check? counted)
         allowed (filter allowed-check? counted)
         fails (filter #(contains? fail-verdicts (:verdict %)) live)
         by-fail (counts-by fails)
         vacuous (filter :vacuous results)
         refused (filter #(and (= :match (:verdict %)) (not (:vacuous %))) controls)
         ;; an absence nobody vouched for; a disabled match nobody saw
         ;; enabled is vacuous instead (pin P2), so it is not here
         uncorroborated (remove :corroborated (remove #(= :disabled (get-in % [:seen :answer])) refused))
         of-denials (or (:denials planned) (count denials))
         of-controls (or (:controls planned) (count controls))
         ;; sl-p2ou: the evidence ratios keep the plan's denominator too
         of-allowed (or (:allowed planned) (count allowed))
         of-shown (or (:shown planned) (count shown))]
     {:page-denials {:of of-denials
                     :demonstrated (count (filter #(and (= :match (:verdict %)) (not (:vacuous %))) denials))
                     :vacuous (count (filter :vacuous denials))
                     ;; sl-c809 (R11): counted apart — a dead app is nothing
                     ;; demonstrated and nothing found
                     :unobserved (count (filter #(= :unobserved (:verdict %)) denials))
                     :not-run (max 0 (- of-denials (count denials)))}
      :control-denials {:of of-controls
                        ;; an absence vouched for by a sighting, or a disabled
                        ;; control some allowed user saw enabled (S16, pin P2)
                        :demonstrated (count (filter :corroborated refused))
                        :not-corroborated (count uncorroborated)
                        :present (count (filter #(= :escalation (:verdict %)) controls))
                        :not-reached (count (filter #(= :not-reached (:verdict %)) controls))
                        :vacuous (count (filter :vacuous controls))
                        :unobserved (count (filter #(= :unobserved (:verdict %)) controls))
                        :not-run (max 0 (- of-controls (count controls)))}
      :not-corroborated-by (->> uncorroborated
                                (map (fn [{:keys [cell not-corroborated]}]
                                       {:element (:element cell) :interface (:interface cell)
                                        :reason (:reason not-corroborated :nobody-shown)
                                        :text (:text not-corroborated)}))
                                distinct
                                vec)
      :controls-shown {:of of-shown
                       :shown (count (filter #(= :match (:verdict %)) shown))
                       :not-run (max 0 (- of-shown (count shown)))}
      :allowed {:of of-allowed
                :let-in (count (filter #(= :match (:verdict %)) allowed))
                :not-run (max 0 (- of-allowed (count allowed)))}
      :failures {:escalation (get by-fail :escalation 0)
                 :broken-entitlement (get by-fail :broken-entitlement 0)
                 :class-mismatch (get by-fail :class-mismatch 0)
                 :unclassified (get by-fail :unclassified 0)
                 :unobserved (count (filter #(= :unobserved (:verdict %)) results))}
      :vacuous-by (->> vacuous
                       (map (fn [{:keys [cell vacuous]}]
                              (cond-> {:subject (:subject cell) :interface (:interface cell) :reason vacuous}
                                ;; pin P2: which control nobody saw enabled
                                (= :nobody-saw-it-enabled vacuous) (assoc :control (:element cell)))))
                       distinct
                       ;; S21: where a lost session was lost, and what was
                       ;; checked in between
                       (map (fn [{:keys [subject interface reason] :as e}]
                              (if (= :session-lost reason)
                                (merge e (lost-bracket results subject interface))
                                e)))
                       vec)
      :unprovisioned (count (filter #(= :unprovisioned (:status %)) sessions))
      ;; sl-c809 pin P2: logins the app never answered (observation-class)
      :logins-unobserved (count (filter unobserved-login? sessions))
      ;; sl-lmdi (b): TYPES, as the dry run counts them — a costume type on
      ;; two instances is one type this release cannot run
      :unprovisionable (count (distinct (map :subject (filter #(= :unprovisionable (:status %)) sessions))))
      :aborted (count (filter #(= :aborted (:status %)) sessions))})))

(defn unobserved-login?
  "A session whose declared login failed because the app never answered
   (the failing step's error is observation-class, sl-c809 pin P2) — it
   reads like an unobserved visit: exit 4, not a failed login's 1."
  [{:keys [status unprovisioned]}]
  (and (= :unprovisioned status) (= :observation (:class unprovisioned))))

(defn exit-code
  "The matrix's own exit code (S7, S13, R10, plan call C5): 4 when any visit
   was unobserved (the browser's transport died — a degraded measurement)
   or any session ABORTED (the executor threw inside it, sl-beaw pin P1 —
   the same razor: the measurement was never made, nothing was found);
   else 1 when a declared login FAILED (`:unprovisioned`) or any non-vacuous
   check carries a failing verdict; else 0. Vacuous checks (matching
   results of an unproven session) never move it; unprovisionable types
   are a count; there is no floor — zero of eight demonstrated is exit 0."
  [results sessions]
  (let [live (remove :vacuous results)]
    (cond
      (some #(= :unobserved (:verdict %)) results) 4
      (some #(= :aborted (:status %)) sessions) 4
      ;; sl-c809 pin P2: a login the app never answered is unobserved, 4
      (some unobserved-login? sessions) 4
      (some #(= :unprovisioned (:status %)) sessions) 1
      (some #(contains? fail-verdicts (:verdict %)) live) 1
      :else 0)))
