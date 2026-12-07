(ns shiftlefter.denials.executor
  "The derived-denials executor, slice one (sl-5ns1; parent sl-nmrc): the
   access-matrix plan sl-snuc built, checked against the project's own
   running application in fresh browsers, in the interface's own settings
   (headless only when the interface sets it), each page visit named by the
   settle rule and judged against the declared expectation.

   For each session row of the plan, in plan order (sessions run one after
   another in this slice, plan call C7):

   1. `session/authenticated-as` — a fresh browser for the user type, as
      the subjects glossary declares it (anonymous, or the type's declared
      macro recipe). A declared recipe that fails is `:unprovisioned` and
      fails the run (S7); other shapes are `:unprovisionable`, named and
      counted (the next slice).
   2. That session's checks from `:cells`, already in the S6 bracket order.
      - A DIRECT check opens the door's address and runs `settle/poll-visit`
        over `observe/look` until the visit is named or the deadline passes.
      - The CONTROL checks sharing an `:on-page` (S19) are one visit (pin
        P2, sl-ilq3): the page settles once as recognized for this user
        (S12 point 6); when it refused the user every check in the group
        is `:not-reached` and says so; else `settle/poll-group` looks for
        every control together — a refusal control through the quiet
        period after settle (`negative-control-quiet-ms`, sl-20ek), a
        SHOWN check (`:expected :present`, S18) until the verification
        deadline.
      - After every session, `verdict/corroborate` marks each absence
        vouched for by a shown check of the same control (pins P1/P4).
      - A transport-class throw mid-visit records the check `:unobserved`
        and the loop goes on (plan call C5).
   3. `verdict/judge` per check, `verdict/apply-vacuity` per session, then
      the summary and the matrix exit code.

   Timing: the deadline is the verify-class deadline `should see` has
   (`step/verify-timing-defaults`, every config rung above it); the look
   interval is the same class's; the settle time is `:settle-ms` (S12),
   resolved per instance by the same ladder.

   Every browser is closed in a `finally`. Nothing here acts on a page —
   the executor opens addresses and reads (S15 as asked).

   The clock (sl-dej4): `run-matrix!` takes `:clock {:now :sleep}` in the
   shape `settle` polls on; every poll and every timestamp the executor
   and `session` take run on it. Absent, it is the JVM's — production
   never passes one; the tests pass a scripted clock so no executor test
   sleeps for real or fails when the machine is starved."
  (:require [shiftlefter.browser.errors :as browser-errors]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.capabilities.ctx :as cap]
            [shiftlefter.denials.observe :as observe]
            [shiftlefter.interrupt :as interrupt]
            [shiftlefter.denials.planner :as planner]
            [shiftlefter.denials.record :as record]
            [shiftlefter.denials.session :as session]
            [shiftlefter.denials.settle :as settle]
            [shiftlefter.denials.verdict :as verdict]
            [shiftlefter.intent.loader :as loader]
            [shiftlefter.intent.resolve :as intent-resolve]
            [shiftlefter.step :as step]
            [shiftlefter.stepengine.exec.abort :as abort]))

;; -----------------------------------------------------------------------------
;; Timing
;; -----------------------------------------------------------------------------

(def negative-control-quiet-ms
  "sl-20ek (the Chair, 11-22 22:13; the 0.5.8 stopgap for sl-ojk5): how long
   a REFUSED control (expected absent or disabled) is watched after its
   page settles before its negative verdict is judged. One constant, not a
   `:timing` key. The control must stay negative the whole time: one
   enabled look inside the period is a sighting (`:present`). The page's
   controls share one clock (sl-fdv7, the joint poll), so the period is
   paid once per page visit, not per control; a visit with no refused
   control does not wait. Long enough to dwarf the clock skew between two
   users' settles (sl-ojk5, comparing from page open, is 0.5.9's)."
  5000)

(defn timings
  "`{:deadline-ms :interval-ms :settle-ms :quiet-ms :sources {…}}` for
   `instance`, down the config ladder (instance > interface > global >
   class default); `:quiet-ms` is the constant `negative-control-quiet-ms`
   (sl-20ek), carried so the record states it."
  [{:keys [interfaces timing]} instance]
  (let [ctx (with-meta (cond-> {}
                         (seq interfaces) (cap/assoc-run-interfaces interfaces)
                         (seq timing) (cap/assoc-run-timing timing))
              {:step/interface instance})
        base (step/timing ctx {:defaults step/verify-timing-defaults :default-type :web})
        settle (step/timing-value ctx :settle-ms {:default-type :web})]
    {:deadline-ms (:deadline-ms base)
     :interval-ms (:interval-ms base)
     :settle-ms (:value settle)
     :quiet-ms negative-control-quiet-ms
     :sources {:deadline (:deadline-source base)
               :interval (:interval-source base)
               :settle (:source settle)}}))

(def monotonic-clock
  "The default clock: the JVM's monotonic one (sl-4dih — every time the
   matrix keeps is elapsed time, never a wall time) and `Thread/sleep`."
  {:now settle/monotonic-ms
   :sleep #(Thread/sleep (long %))})

(defn- clock-of
  "`opts` `:clock` over the JVM's, so a partial clock still has both fns."
  [opts]
  (merge monotonic-clock (:clock opts)))

;; -----------------------------------------------------------------------------
;; One visit
;; -----------------------------------------------------------------------------

(defn- base-url [interfaces instance]
  (get-in interfaces [instance :config :base-url]))

(defn- url-for
  "Where a door is: the instance's base joined to the door path by THE
   join (`intent-resolve/join-base`), the same location every look judges
   the address against (sl-5tam)."
  [interfaces instance path]
  (intent-resolve/join-base (base-url interfaces instance) path))

(defn- observation-throw? [t]
  (and (instance? clojure.lang.ExceptionInfo t)
       (or (= :observation (:error/class (ex-data t)))
           (browser-errors/observation-error? t))))

(defn- unobserved [t]
  {:outcome :unobserved :error (ex-message t)})

(defn- ambiguous-throw? [t]
  (and (instance? clojure.lang.ExceptionInfo t) (observe/ambiguous-element? t)))

(def ^:private abort-said "run aborted (Ctrl-C or sl daemon abort)")

(defn- stopping?
  "sl-zmch: is the run stopping? A thread interrupt (R3 on sl-beaw) OR the
   run's abort request (`abort/requested?`: Ctrl-C, `sl daemon abort`, a
   crash) — the abort is a process flag, never an interrupt, so reading the
   interrupt alone let a stopped run open every remaining session."
  []
  (or (.isInterrupted (Thread/currentThread)) (abort/requested?)))

(defn- abort-row
  "An `:aborted` session's `:aborted` value for a stop that is not a throw."
  [when-said]
  (if (.isInterrupted (Thread/currentThread))
    {:error (str "run interrupted " when-said) :class "java.lang.InterruptedException" :frames []}
    {:error (str abort-said " " when-said) :class "shiftlefter.abort" :frames []}))

(defn- failed-read-throw? [t]
  (and (instance? clojure.lang.ExceptionInfo t) (observe/observation-failed? t)))

(defn- failed-read
  "sl-b2fz: a look that FAILED — a reference the resolver could not read, a
   driver answer that is not absence, a node stale at every look. The visit
   is UNCLASSIFIED with reason `:observation-failed` (Tower's GO: exit 1,
   like the two-matches case — the browser answered; the reference or the
   page was wrong), a counted failure of the cell; never \"absent\", which
   a shown check would corroborate into a demonstrated denial."
  [t]
  {:outcome :unclassified :elapsed-ms 0
   :unclassified {:reason :observation-failed :text (ex-message t)}})

(defn- ambiguous
  "sl-jmks: a landmark or control that matched two elements. The visit is
   UNCLASSIFIED with that reason — a counted, visible failure of the cell
   (`failed: … unclassified N`), so the run fails as for any failed cell;
   never \"absent\" (which could read a denial or an escalation off a
   binding that names two things) and never a crash of the matrix."
  [t]
  {:outcome :unclassified :elapsed-ms 0
   :unclassified {:reason :ambiguous-element :text (ex-message t)}})

(defn- landmark-and-refusal
  "sl-i5a2 (Chair 11-22: plain unclassified, the safe floor): a visit that
   SETTLED on the page's own landmark and an in-page refusal both showing
   is UNCLASSIFIED — never the refusal (a demonstrated denial off a page
   that was showing) and never let in. The settle times stay on the
   record; any other result passes through."
  [{:keys [outcome answer last-url] :as r}]
  (if (and (= :named outcome) (settle/both-answer? answer))
    (let [cls (:landmark-and-refusal answer)]
      (-> r
          (dissoc :answer :flash)
          (assoc :outcome :unclassified
                 :elapsed-ms (:settled-ms r)
                 :unclassified {:reason :landmark-and-refusal :refusal cls :url last-url
                                :text (str "the page's landmark and refusal " (pr-str cls)
                                           " were both showing")})))
    r))

(defn- visit-page!
  "Open `region`'s door at `path` and name the visit. Returns the settle
   record (`:outcome :named|:unclassified …`) with `:grade` from the last
   look, or `{:outcome :unobserved}` on a transport-class throw."
  [browser {:keys [intents instance interfaces classes clock]} region path tm]
  (try
    ;; sl-c809 pin P1: a navigation the browser itself reports as failed
    ;; (net::ERR_CONNECTION_REFUSED and its kin, a page-load timeout) is
    ;; :observation — the same classification the navigation step uses,
    ;; so a dead app reads UNOBSERVED, never a verdict about the app.
    (let [url (url-for interfaces instance path)]
      (browser-errors/classify-navigation #(bp/open-to! browser url) url))
    (let [last-look (atom nil)
          look-fn (fn []
                    (let [l (observe/look browser {:intents intents :instance instance
                                                   :base-url (base-url interfaces instance)
                                                   :page region :door-path path :classes classes})]
                      (reset! last-look l)
                      l))
          r (settle/poll-visit look-fn (merge tm clock))]
      (assoc (landmark-and-refusal r) :grade (:grade @last-look)))
    (catch Throwable t
      (interrupt/rethrow-if-interrupt! t)
      (cond
        (observation-throw? t) (unobserved t)
        (ambiguous-throw? t) (ambiguous t)
        (failed-read-throw? t) (failed-read t)
        :else (throw t)))))

(defn- run-direct
  [browser env check tm]
  (let [region (get-in check [:cell :region])
        path (get-in check [:door :path])]
    (visit-page! browser env region path tm)))

(defn- door-path
  "`region`'s door path on `instance`, or nil."
  [{:keys [intents instance]} region]
  (get-in (loader/get-location intents region) [instance :path]))

(defn- page-lost
  "sl-t7l1 (the Chair's partial fix, 11-20): a page's control group is
   looked for on a page that settled as recognized — but the app may have
   moved on (a delayed redirect). At the group's last look the page's OWN
   recognition is taken again, with the visit's recognizer
   (`observe/recognized`: address and landmark, or address alone for a page
   with no landmark). nil when it still holds; `{:url u}` when it does not;
   `{:error t}` when that look itself failed."
  [browser {:keys [intents instance interfaces]} page]
  (try
    (let [url (str (bp/get-url browser))]
      (when-not (:recognized? (observe/recognized browser intents page instance
                                                  (base-url interfaces instance) url))
        {:url url}))
    (catch Throwable t
      (interrupt/rethrow-if-interrupt! t)
      (if (or (observation-throw? t) (ambiguous-throw? t) (failed-read-throw? t))
        {:error t}
        (throw t)))))

(defn- lost-window
  "The record of a control check whose page was gone at its group's last
   look: the window is DISCARDED — neither its denial nor its escalation is
   credited — and the cell is unclassified, naming the page and where the
   browser was (Tower: a counted failure, exit 1; skipping it would hide
   that the run proved less than it claims)."
  [visit page url]
  (merge visit {:outcome :unclassified :elapsed-ms 0 :on-page page
                :unclassified {:reason :page-lost :url url
                               :text (str page " was no longer showing at the last look (the browser was at "
                                          url "); this window is discarded")}}))

(defn- look-for-controls
  "The second half of a page's control checks, on a page already settled as
   recognized: every control looked for TOGETHER (sl-fdv7, the joint poll),
   from the page settle, each through its own window — a SHOWN check
   (`:expected :present`) until the verification deadline, a refusal
   control through the quiet period after settle (sl-20ek:
   `negative-control-quiet-ms`; one settle time before it, sl-ilq3) —
   once for the page, since the poll is joint. Every time on the records is
   from that settle, the same clock for every control and every user, so
   corroboration compares like with like. A look that throws ends THAT
   check (unobserved, ambiguous, a failed read); the others go on."
  [browser {:keys [intents instance clock] :as env} checks visit tm]
  (let [window-of #(if (= :present (:expected %)) (:deadline-ms tm) negative-control-quiet-ms)
        state-fn (fn [check]
                   (let [element (get-in check [:cell :element])]
                     (fn []
                       (try
                         ;; S16: each look is :present (enabled), :disabled or nil
                         (observe/control-state browser intents element instance)
                         (catch Throwable t
                           (interrupt/rethrow-if-interrupt! t)
                           (if (or (observation-throw? t) (ambiguous-throw? t) (failed-read-throw? t))
                             {:error t}
                             (throw t)))))))
        results (settle/poll-group (mapv (fn [c] {:state-fn (state-fn c) :window-ms (window-of c)}) checks)
                                   (merge tm clock))
        ;; sl-t7l1: the page's own recognition, again, at the group's end
        lost (page-lost browser env (:on-page (first checks)))
        lost-error (:error lost)]
    (mapv (fn [check r]
            (let [page (:on-page check)
                  r (cond
                      (:error r) r
                      lost-error {:error lost-error}
                      :else r)]
              (cond
                (and lost (not lost-error) (not (:error r)))
                (lost-window visit page (:url lost))

                (:error r)
                (let [t (:error r)]
                  (cond
                    (observation-throw? t) (unobserved t)
                    (ambiguous-throw? t) (merge visit (assoc (ambiguous t) :on-page page))
                    :else (merge visit (assoc (failed-read t) :on-page page))))

                :else
                (merge visit
                       {:outcome :named :answer (:answer r) :on-page page
                        :visible-after-ms (:visible-after-ms r)
                        :window-ms (:window-ms r)
                        :page-settled-ms (:settled-ms visit)
                        :looked-for-ms (:looked-for-ms r)
                        ;; Tower's condition 3: the longest cycle of the
                        ;; group's poll — the resolution of every time above
                        :cycle-ms (:cycle-ms r)}))))
          checks results)))

(defn- run-controls
  "A session's control checks that share an `:on-page`, in ONE visit
   (Tower's pin P2 on sl-ilq3): settle the page recognized for this user
   once; refused there → every check `:not-reached`; unclassified there →
   every check `:unclassified`; else look for every control together
   (sl-fdv7).
   Returns the `:seen` records in check order."
  [browser {:keys [instance] :as env} checks tm]
  (let [page (:on-page (first checks))
        path (when page (door-path env page))
        each (fn [seen] (mapv (constantly seen) checks))]
    (cond
      (nil? page)
      (each {:outcome :not-reached :reason :no-page
             :text "no page to look on: this user is allowed nowhere"})

      (nil? path)
      (each {:outcome :not-reached :reason :no-door
             :text (str "no door: " page " has no address on " (name instance))})

      :else
      (let [visit (visit-page! browser env page path tm)]
        (case (:outcome visit)
          :unobserved (each visit)
          :unclassified (each (assoc visit :on-page page))
          (if (not= :let-in (:answer visit))
            (each {:outcome :not-reached :reason :refused :on-page page
                   :refusal (:answer visit)
                   :text (str "not reached: refused at " page " (" (pr-str (:answer visit)) ")")})
            (look-for-controls browser env checks visit tm)))))))

(defn- judged [{:keys [accepts]} check seen]
  (assoc check :seen seen :verdict (verdict/judge check seen accepts)))

(defn- groups
  "A session's cells as visit groups: each direct check alone, consecutive
   control checks sharing an `:on-page` together (pin P2)."
  [cells]
  (reduce (fn [acc c]
            (let [last-group (peek acc)]
              (if (and (= :presence (:check c))
                       (= :presence (:check (first last-group)))
                       (= (:on-page c) (:on-page (first last-group))))
                (conj (pop acc) (conj last-group c))
                (conj acc [c]))))
          []
          cells))

(defn- run-group
  [browser env group tm]
  (if (= :presence (:check (first group)))
    (mapv #(judged env %1 %2) group (run-controls browser env group tm))
    (let [c (first group)]
      [(judged env c (run-direct browser env c tm))])))

;; -----------------------------------------------------------------------------
;; One session
;; -----------------------------------------------------------------------------

(defn- session-cells [plan subject instance]
  (filterv #(and (= subject (get-in % [:cell :subject]))
                 (= instance (get-in % [:cell :interface])))
           (:cells plan)))

(defn- proof-row [plan subject instance]
  (some #(when (and (= subject (:subject %)) (= instance (:interface %))) %)
        (:proving plan)))

(defn- at-check
  "Where a session died, for its `:aborted` record."
  [c]
  (when c
    (let [{:keys [region element subject]} (:cell c)]
      (cond-> {:subject subject}
        element (assoc :control element)
        (not element) (assoc :page region)))))

(defn- run-session*
  "One session row → `{:session {…} :results […]}`.

   A throw that is not observation-class (those are `:unobserved` visits,
   handled per check) ends THIS session only (Tower's pin P1 on sl-beaw):
   the row is `:status :aborted` naming the error and the check in flight,
   the results judged so far ride along with every match stamped vacuous
   (the session's proof never closed), the browser is closed, and the
   matrix goes on to the next session. The record says where it died; the
   exit code is 4 (R10: degraded — the measurement was never made)."
  [{:keys [plan interfaces registry config stepdefs run-seed intents classes accepts clock]}
   {:keys [subject interface] :as row}]
  (let [tm (timings {:interfaces interfaces :timing (:timing config)} interface)
        base (assoc row :timings tm)
        done (atom [])
        current (atom nil)
        ;; sl-7h2d: the session's driver, read when it aborts
        evidence (atom nil)]
    (try
      (let [auth (session/authenticated-as {:type subject :instance interface
                                            :session (select-keys row [:auth :wears])
                                            :interfaces interfaces :registry registry
                                            :config config :stepdefs stepdefs
                                            :timing (:timing config)
                                            :enforcement (:enforcement config)
                                            :run-seed run-seed
                                            :clock clock})]
        (cond
          (:unprovisionable auth)
          {:session (assoc base :status :unprovisionable :unprovisionable (:unprovisionable auth))
           :results []}

          ;; sl-zmch: a login the abort cut short (its steps skipped at the
          ;; step boundary) is not a failed login
          (and (:unprovisioned auth) (stopping?))
          {:session (assoc base :status :aborted :aborted (abort-row "during this type's login"))
           :results []}

          (:unprovisioned auth)
          {:session (assoc base :status :unprovisioned :unprovisioned (:unprovisioned auth))
           :results []}

          :else
          (let [{:keys [ctx browser login]} (:ok auth)
                env {:intents intents :instance interface :interfaces interfaces :classes classes
                     :accepts accepts :clock clock}
                cells (session-cells plan subject interface)]
            (try
              (doseq [g (groups cells)]
                (reset! current (first g))
                ;; sl-zmch: a stopping run looks at nothing more; the
                ;; session is :aborted at this check (the catch below)
                (when (stopping?)
                  (throw (ex-info (str abort-said " before this check") {:type :denials/run-stopped})))
                (swap! done into (run-group browser env g tm)))
              {:session (assoc base :status :provisioned :login login)
               :results (verdict/apply-vacuity @done (proof-row plan subject interface))}
              (catch Throwable t
                ;; sl-7h2d: before the close, so it says what was running
                (reset! evidence (session/driver-evidence ctx))
                (throw t))
              (finally
                (session/close! ctx {:interfaces interfaces :registry registry}))))))
      (catch Throwable t
        ;; R3: an interrupt is caught here like any throw; restore the flag
        ;; so the run's own stop machinery (and the next session's gate
        ;; above) sees it — bare or wrapped (sl-900i).
        (when (interrupt/interrupt? t)
          (interrupt/restore-flag!))
        {:session (assoc base :status :aborted
                         :aborted (cond-> (record/abort-record t)
                                    @current (assoc :at (at-check @current))
                                    (seq @evidence) (assoc :drivers @evidence)))
         :results (verdict/stamp-vacuous @done :session-aborted)}))))

;; -----------------------------------------------------------------------------
;; The matrix
;; -----------------------------------------------------------------------------

(defn- run-session
  "`run-session*` behind the stop gate (R3 on sl-beaw; sl-zmch): once the
   run is stopping — the thread interrupted, or the run's abort requested —
   no further session opens a browser; its row says so."
  [{:keys [interfaces config] :as opts} {:keys [interface] :as row}]
  (if (stopping?)
    {:session (assoc row
                     :timings (timings {:interfaces interfaces :timing (:timing config)} interface)
                     :status :aborted
                     :aborted (abort-row "before this session started"))
     :results []}
    (run-session* opts row)))

(defn- planned-counts
  "The plan's denial, refusal-control, allowed and shown checks (the
   revisit excluded) — the denominators the headline keeps from run to run
   (sl-tf6n, call C9; the two evidence ratios too since sl-p2ou)."
  [plan]
  (let [counted (remove :revisit (:cells plan))
        presence? #(= :presence (:check %))]
    {:denials (count (filter #(= :denial (:check %)) counted))
     :controls (count (filter #(and (presence? %) (not= :present (:expected %))) counted))
     :allowed (count (filter #(= :allowed (:check %)) counted))
     :shown (count (filter #(and (presence? %) (= :present (:expected %))) counted))}))

(defn run-matrix!
  "Run the plan. `opts`: `:plan` (planner/plan), `:intents`, `:interfaces`,
   `:config` (the loaded config — :timing, :enforcement, :runner for the
   macro registry), `:expectations` (expectations/read-file :ok — the
   refusal classes in file order), `:registry` (adapter registry; nil =
   default), `:stepdefs`, `:run-seed`, `:group-label` (the setup group the
   matrix ran inside, nil on the classic path), `:clock` (`{:now :sleep}`;
   nil = the JVM's).

   Returns `{:group :sessions […] :results […] :summary {…} :exit-code n
   :timings {…}}`."
  [{:keys [plan expectations interfaces group-label] :as opts}]
  (let [classes (observe/web-classes expectations)
        accepts (observe/element-answers expectations)
        clock (clock-of opts)
        runs (mapv #(run-session (assoc opts :classes classes :accepts accepts :clock clock) %)
                   (:session-rows plan))
        ;; S14/R10: a type with no session anywhere is not in the sessions
        ;; table, but it is named and counted — as a row of its own here.
        sessions (into (mapv :session runs)
                       (for [t (planner/sessionless-types plan)]
                         {:subject t :interface nil :status :unprovisionable
                          :unprovisionable {:kind :no-session}}))
        ;; S18 point 5 (pins P1/P4): corroboration crosses sessions — a
        ;; visitor's absence is vouched for by the member's sighting.
        results (verdict/corroborate (vec (mapcat :results runs)))]
    {:group group-label
     :sessions sessions
     :results results
     :summary (verdict/summary results sessions (planned-counts plan))
     :exit-code (verdict/exit-code results sessions)
     :timings (into {} (map (fn [k] [k (timings {:interfaces interfaces :timing (:timing (:config opts))} k)])
                            (distinct (map :interface (:session-rows plan)))))}))
