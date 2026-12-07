(ns shiftlefter.denials.record
  "THE RECORD of a derived-denials matrix — the `:matrix` section of the
   run's data (sl-beaw; stage 2 sitting ruling S23: the data file is the
   record, the console block, the HTML section and the JUnit suite are views
   of it, built FROM this one structure so they cannot disagree).

   One shape for the dry run and the live run, told apart by `:status`:

   | `:status`   | when                                              | carries                          |
   |-------------|---------------------------------------------------|----------------------------------|
   | `:planned`  | `--dry-run`                                       | the plan half                    |
   | `:ran`      | a live run that executed the matrix               | the plan half + the run half     |
   | `:skipped`  | `--skip-denials`                                  | `:reason :filter`, `:text`       |
   | `:not-run`  | the matrix's setup group never reached its checks | `:reason`, `:text`               |
   | `:aborted`  | the executor threw outside any session            | the plan half, `:reason`, `:text`|

   The plan half (`:group :bounds :timing :sessions :pages :controls :checks
   :summary :warnings :errors`) is identical on a dry run and a live run; the
   run half (a session's `:status` past `:planned` with its `:login` /
   `:unprovisioned` / `:unprovisionable` / `:aborted`, a check's `:seen`,
   `:verdict` and marks, and `:result`) exists only under `:ran`.

   Every closed set of values the record uses lives ONCE here, in
   `value-sets`; the spec below is built from them and the `denials-record`
   agent-doc topic documents them in `<!-- values: NAME -->` tables that a
   test holds equal to these sets, both ways. A new value is a new member of
   a set and a new table row; a new fact is a new optional key. No key ever
   changes meaning (the REPORTS.md rule).

   Pure. `section` is a projection of the planner's output and the
   executor's result — neither of those changes shape for this."
  (:require [clojure.spec.alpha :as s]
            [clojure.spec.gen.alpha :as gen]
            [shiftlefter.denials.planner :as planner]
            [shiftlefter.denials.verdict :as verdict]
            [shiftlefter.step :as step]))

;; -----------------------------------------------------------------------------
;; The closed value sets (documented in the `denials-record` topic)
;; -----------------------------------------------------------------------------

(def statuses #{:planned :ran :skipped :not-run :aborted})

(def reasons
  "Why a record is `:skipped`, `:not-run` or `:aborted`."
  #{:filter :group-did-not-run :group-skipped :group-planning-failed :exception})

(def session-statuses #{:planned :provisioned :unprovisioned :unprovisionable :aborted})
(def login-kinds #{:anonymous :macro :fn})
(def unprovisionable-kinds #{:costume :costume-layer :undeclared :no-session})
(def gap-kinds
  "sl-pr19: why a gap known before the run is one (`planner/gaps`)."
  #{:no-session :costume :costume-layer})
(def recognitions #{:landmark :address-only})
(def check-kinds #{:allowed :denial :shown :refusal})
(def expected-froms #{:allowed :cell :default :subject-default :element-default})
(def proves-marks #{:first :last})
(def outcomes #{:named :unclassified :not-reached :unobserved})
(def fixed-answers
  "The answers that are not a project's own refusal class (`:disabled`:
   S16, sl-tf6n)."
  #{:let-in :present :disabled :absent})
(def unclassified-reasons #{:nothing-declared :never-settled :ambiguous-element :observation-failed :page-lost
                            :landmark-and-refusal})
(def not-reached-reasons #{:no-page :no-door :refused})
(def verdicts #{:match :escalation :broken-entitlement :class-mismatch :unclassified :unobserved :not-reached})
(def vacuity-reasons (set (keys verdict/vacuity-text)))
(def not-corroborated-reasons #{:nobody-shown :late})
(def error-classes
  "The failing login step's error class, when it carries one — the
   step/adapter contract's own set (`step/error-classes`, sl-kowi):
   `:observation` is a login the app never answered (sl-c809 pin P2)."
  step/error-classes)
(def matrix-exit-codes #{0 1 4})

(def value-sets
  "Set name (the topic's `<!-- values: NAME -->` marker) → the set."
  {:status statuses
   :reason reasons
   :session-status session-statuses
   :login-kind login-kinds
   :unprovisionable-kind unprovisionable-kinds
   :gap-kind gap-kinds
   :recognition recognitions
   :check check-kinds
   :expected-from expected-froms
   :proves proves-marks
   :outcome outcomes
   :answer fixed-answers
   :grade recognitions
   :unclassified-reason unclassified-reasons
   :not-reached-reason not-reached-reasons
   :verdict verdicts
   :vacuity-reason vacuity-reasons
   :not-corroborated-reason not-corroborated-reasons
   :error-class error-classes})

;; -----------------------------------------------------------------------------
;; The spec
;; -----------------------------------------------------------------------------

;; Four specs below (`::session`, `::seen`, `::check`, `::section`) are a key
;; shape followed by a predicate that says what each status carries. A
;; random shape seldom satisfies such a predicate (measured for `::section`:
;; 49 of 2000), so spec's default generator, which retries 100 times and
;; then throws, failed about one run in three (sl-so82). Each of the four
;; therefore has a generator: the random shape, REPAIRED to agree with its
;; own status, with the missing parts taken from a generated set of spares.
;; The predicates are untouched, and spec checks every generated value
;; against them, so a wrong repair fails every time, never now and then.
;;
;; `clojure.spec.gen.alpha` loads test.check lazily, at the first call of a
;; generator: validating a record never needs it on the classpath.

(defn- with-spares
  "A generator of `(repair shape-value spares)`: a value of the key spec
   `shape` and a map of spare parts (`spares`: key → generator)."
  [shape spares repair]
  (gen/fmap (fn [[m spare]] (repair m spare))
            (gen/tuple (s/gen shape)
                       (apply gen/hash-map (mapcat identity spares)))))

(defn- ensure-keys
  "`m`, with each of `ks` it lacks taken from `spare`."
  [m spare ks]
  (merge (select-keys spare ks) m))

(defn- repair-session [m spare]
  (let [parts {:provisioned :login :unprovisioned :unprovisioned
               :unprovisionable :unprovisionable :aborted :aborted}]
    (if-let [k (parts (:status m))]
      (ensure-keys m spare [k])
      (apply dissoc m (vals parts)))))

(defn- repair-seen [m spare]
  (ensure-keys m spare [({:named :answer :unclassified :unclassified
                          :not-reached :reason :unobserved :error} (:outcome m))]))

(defn- repair-check
  "A page check names a page and no control, a control check the reverse;
   `:seen` and `:verdict` come together or not at all (decided by `:seen`)."
  [m spare]
  (let [m (if (contains? #{:allowed :denial} (:check m))
            (-> m (dissoc :control) (ensure-keys spare [:page]))
            (-> m (dissoc :page) (ensure-keys spare [:control])))]
    (if (contains? m :seen)
      (ensure-keys m spare [:verdict])
      (dissoc m :verdict))))

(defn- unjudged [check] (dissoc check :seen :verdict))

(defn- update-present [m k f]
  (if (contains? m k) (update m k f) m))

(defn- repair-section [m spare]
  (case (:status m)
    :planned (-> (ensure-keys m spare [:bounds])
                 (dissoc :result :reason)
                 (update-present :sessions
                                 (partial mapv #(if (contains? #{:planned :unprovisionable} (:status %))
                                                  %
                                                  (assoc (select-keys % [:subject :interface]) :status :planned))))
                 (update-present :checks (partial mapv unjudged)))
    :ran (-> (ensure-keys m spare [:bounds :result])
             (dissoc :reason)
             (update-present :sessions (partial filterv #(not= :planned (:status %))))
             (update-present :checks (partial filterv :verdict)))
    :skipped (-> (ensure-keys m spare [:text]) (assoc :reason :filter) (dissoc :bounds))
    :not-run (-> (ensure-keys m spare [:text])
                 (assoc :reason (:not-run-reason spare))
                 (dissoc :bounds))
    :aborted (-> (ensure-keys m spare [:text :bounds :frames])
                 (assoc :reason :exception)
                 (dissoc :result)
                 (update-present :checks (partial mapv unjudged)))))

(s/def ::status statuses)
(s/def ::reason reasons)
(s/def ::text string?)
(s/def ::group (s/nilable string?))
(s/def ::ms (s/nilable number?))

;; sessions
(s/def :shiftlefter.denials.record.session/subject keyword?)
(s/def :shiftlefter.denials.record.session/interface (s/nilable keyword?))
(s/def :shiftlefter.denials.record.session/status session-statuses)
(s/def :shiftlefter.denials.record.login/kind login-kinds)
(s/def :shiftlefter.denials.record.login/ms number?)
(s/def :shiftlefter.denials.record.login/recipe string?)
(s/def :shiftlefter.denials.record.session/login
  (s/keys :req-un [:shiftlefter.denials.record.login/kind :shiftlefter.denials.record.login/ms]
          :opt-un [:shiftlefter.denials.record.login/recipe]))
(s/def :shiftlefter.denials.record.unprovisionable/kind unprovisionable-kinds)
(s/def :shiftlefter.denials.record.session/unprovisionable
  (s/keys :req-un [:shiftlefter.denials.record.unprovisionable/kind]))
(s/def :shiftlefter.denials.record.unprovisioned/error (s/nilable string?))
(s/def :shiftlefter.denials.record.unprovisioned/class error-classes)
;; sl-jbuz: the login's browser could not be started at all
(s/def :shiftlefter.denials.record.unprovisioned/stage #{:launch})
(s/def :shiftlefter.denials.record.session/unprovisioned
  (s/keys :req-un [:shiftlefter.denials.record.unprovisioned/error]
          :opt-un [:shiftlefter.denials.record.unprovisioned/class
                   :shiftlefter.denials.record.unprovisioned/stage]))
(s/def :shiftlefter.denials.record.aborted/error string?)
(s/def :shiftlefter.denials.record.aborted/class string?)
(s/def :shiftlefter.denials.record.frame/class string?)
(s/def :shiftlefter.denials.record.frame/method string?)
(s/def :shiftlefter.denials.record.frame/line (s/nilable int?))
(s/def ::frame
  (s/keys :req-un [:shiftlefter.denials.record.frame/class
                   :shiftlefter.denials.record.frame/method
                   :shiftlefter.denials.record.frame/line]))
(s/def :shiftlefter.denials.record.aborted/frames (s/coll-of ::frame :kind vector?))
;; sl-7h2d: the WebDriver sessions' ChromeDrivers at the moment of the
;; abort — the port each talked to, its pid, and whether it was alive
(s/def :shiftlefter.denials.record.driver/capability keyword?)
(s/def :shiftlefter.denials.record.driver/driver-port (s/nilable pos-int?))
(s/def :shiftlefter.denials.record.driver/driver-pid pos-int?)
(s/def :shiftlefter.denials.record.driver/driver-alive? (s/nilable boolean?))
(s/def :shiftlefter.denials.record.aborted/drivers
  (s/coll-of (s/keys :req-un [:shiftlefter.denials.record.driver/capability]
                     :opt-un [:shiftlefter.denials.record.driver/driver-port
                              :shiftlefter.denials.record.driver/driver-pid
                              :shiftlefter.denials.record.driver/driver-alive?])
             :kind vector?))
(s/def :shiftlefter.denials.record.session/aborted
  (s/keys :req-un [:shiftlefter.denials.record.aborted/error
                   :shiftlefter.denials.record.aborted/class
                   :shiftlefter.denials.record.aborted/frames]
          :opt-un [:shiftlefter.denials.record.aborted/drivers]))
(s/def ::error :shiftlefter.denials.record.aborted/error)
(s/def ::class :shiftlefter.denials.record.aborted/class)
(s/def ::frames :shiftlefter.denials.record.aborted/frames)
(def ^:private session-shape
  (s/keys :req-un [:shiftlefter.denials.record.session/subject
                   :shiftlefter.denials.record.session/interface
                   :shiftlefter.denials.record.session/status]
          :opt-un [:shiftlefter.denials.record.session/login
                   :shiftlefter.denials.record.session/unprovisioned
                   :shiftlefter.denials.record.session/unprovisionable
                   :shiftlefter.denials.record.session/aborted]))
(s/def ::session
  (s/with-gen
    (s/and session-shape
           (fn [{:keys [status login unprovisioned unprovisionable aborted]}]
               (case status
                 :planned (not (or login unprovisioned unprovisionable aborted))
                 :provisioned (some? login)
                 :unprovisioned (some? unprovisioned)
                 :unprovisionable (some? unprovisionable)
                 :aborted (some? aborted))))
    #(with-spares session-shape
       {:login (s/gen :shiftlefter.denials.record.session/login)
        :unprovisioned (s/gen :shiftlefter.denials.record.session/unprovisioned)
        :unprovisionable (s/gen :shiftlefter.denials.record.session/unprovisionable)
        :aborted (s/gen :shiftlefter.denials.record.session/aborted)}
       repair-session)))
(s/def ::sessions (s/coll-of ::session :kind vector?))

;; the matrix lines
(s/def :shiftlefter.denials.record.line/page string?)
(s/def :shiftlefter.denials.record.line/control string?)
(s/def :shiftlefter.denials.record.line/recognition recognitions)
(s/def :shiftlefter.denials.record.line/any? boolean?)
(s/def :shiftlefter.denials.record.line/allowed (s/coll-of keyword? :kind vector?))
(s/def :shiftlefter.denials.record.denied/subject keyword?)
(s/def :shiftlefter.denials.record.denied/interface keyword?)
(s/def :shiftlefter.denials.record.line/denied
  (s/coll-of (s/keys :req-un [:shiftlefter.denials.record.denied/subject
                              :shiftlefter.denials.record.denied/interface
                              ::expected])
             :kind vector?))
(s/def ::page-line
  (s/keys :req-un [:shiftlefter.denials.record.line/page
                   :shiftlefter.denials.record.line/recognition
                   :shiftlefter.denials.record.line/any?
                   :shiftlefter.denials.record.line/allowed
                   :shiftlefter.denials.record.line/denied]))
(s/def ::control-line
  (s/keys :req-un [:shiftlefter.denials.record.line/control
                   :shiftlefter.denials.record.line/any?
                   :shiftlefter.denials.record.line/allowed
                   :shiftlefter.denials.record.line/denied]))
(s/def ::pages (s/coll-of ::page-line :kind vector?))
(s/def ::controls (s/coll-of ::control-line :kind vector?))

;; checks
(s/def ::expected
  (s/or :allowed #{:allowed}
        :present #{:present}
        :class qualified-keyword?
        :classes (s/coll-of qualified-keyword? :kind set? :min-count 1)))
(s/def :shiftlefter.denials.record.check/check check-kinds)
(s/def :shiftlefter.denials.record.check/page string?)
(s/def :shiftlefter.denials.record.check/control string?)
(s/def :shiftlefter.denials.record.check/on-page (s/nilable string?))
(s/def :shiftlefter.denials.record.check/door string?)
(s/def :shiftlefter.denials.record.check/subject keyword?)
(s/def :shiftlefter.denials.record.check/interface keyword?)
(s/def :shiftlefter.denials.record.check/expected-from expected-froms)
(s/def :shiftlefter.denials.record.check/expected-at (s/nilable pos-int?))
(s/def :shiftlefter.denials.record.check/proves proves-marks)
(s/def :shiftlefter.denials.record.check/revisit true?)
(s/def :shiftlefter.denials.record.check/nobody-let-in true?)
(s/def :shiftlefter.denials.record.check/verdict verdicts)
(s/def :shiftlefter.denials.record.check/vacuous vacuity-reasons)
(s/def :shiftlefter.denials.record.check/caveat vacuity-reasons)
(s/def :shiftlefter.denials.record.corroborated/by (s/coll-of keyword? :kind vector? :min-count 1))
(s/def :shiftlefter.denials.record.check/corroborated
  (s/keys :req-un [:shiftlefter.denials.record.corroborated/by]))
(s/def :shiftlefter.denials.record.not-corroborated/reason not-corroborated-reasons)
(s/def :shiftlefter.denials.record.not-corroborated/text string?)
(s/def :shiftlefter.denials.record.check/not-corroborated
  (s/keys :req-un [:shiftlefter.denials.record.not-corroborated/reason]
          :opt-un [:shiftlefter.denials.record.not-corroborated/text]))

(s/def :shiftlefter.denials.record.seen/outcome outcomes)
(s/def :shiftlefter.denials.record.seen/answer (s/or :fixed fixed-answers :class qualified-keyword?))
(s/def :shiftlefter.denials.record.seen/grade (s/nilable recognitions))
(s/def :shiftlefter.denials.record.seen/first-seen-ms number?)
(s/def :shiftlefter.denials.record.seen/settled-ms number?)
(s/def :shiftlefter.denials.record.seen/elapsed-ms number?)
(s/def :shiftlefter.denials.record.seen/visible-after-ms (s/nilable number?))
(s/def :shiftlefter.denials.record.seen/window-ms number?)
(s/def :shiftlefter.denials.record.seen/page-settled-ms number?)
(s/def :shiftlefter.denials.record.seen/looked-for-ms number?)
;; sl-fdv7: the longest poll cycle of the control's page group, in ms —
;; the resolution of its times (Tower's condition 3)
(s/def :shiftlefter.denials.record.seen/cycle-ms number?)
;; sl-3z0k: a refusal whose page was let in at an earlier look — what was
;; seen (when the landmark showed; when the refusal was first seen), never
;; how long the page was shown
(s/def :shiftlefter.denials.record.flash/landmark-seen-at number?)
(s/def :shiftlefter.denials.record.flash/refusal-first-seen-at number?)
(s/def :shiftlefter.denials.record.seen/flash
  (s/keys :req-un [:shiftlefter.denials.record.flash/landmark-seen-at
                   :shiftlefter.denials.record.flash/refusal-first-seen-at]))
(s/def :shiftlefter.denials.record.seen/looks pos-int?)
(s/def :shiftlefter.denials.record.seen/first-url (s/nilable string?))
(s/def :shiftlefter.denials.record.seen/last-url (s/nilable string?))
(s/def :shiftlefter.denials.record.seen/on-page (s/nilable string?))
(s/def :shiftlefter.denials.record.seen/reason not-reached-reasons)
(s/def :shiftlefter.denials.record.seen/refusal qualified-keyword?)
(s/def :shiftlefter.denials.record.seen/text string?)
(s/def :shiftlefter.denials.record.seen/error string?)
(s/def :shiftlefter.denials.record.unclassified/reason unclassified-reasons)
(s/def :shiftlefter.denials.record.unclassified/url (s/nilable string?))
(s/def :shiftlefter.denials.record.unclassified/text string?)
;; sl-i5a2: the in-page refusal that showed with the page's own landmark
(s/def :shiftlefter.denials.record.unclassified/refusal qualified-keyword?)
(s/def :shiftlefter.denials.record.change/landmark-and-refusal qualified-keyword?)
(s/def :shiftlefter.denials.record.change/at number?)
;; sl-i5a2: a never-settled list may hold a look that showed the page's
;; landmark and an in-page refusal together
(s/def :shiftlefter.denials.record.change/answer
  (s/or :seen :shiftlefter.denials.record.seen/answer
        :landmark-and-refusal (s/keys :req-un [:shiftlefter.denials.record.change/landmark-and-refusal])))
(s/def :shiftlefter.denials.record.unclassified/seen
  (s/coll-of (s/keys :req-un [:shiftlefter.denials.record.change/at
                              :shiftlefter.denials.record.change/answer])
             :kind vector?))
(s/def :shiftlefter.denials.record.seen/unclassified
  (s/keys :req-un [:shiftlefter.denials.record.unclassified/reason]
          :opt-un [:shiftlefter.denials.record.unclassified/url
                   :shiftlefter.denials.record.unclassified/seen
                   :shiftlefter.denials.record.unclassified/refusal
                   :shiftlefter.denials.record.unclassified/text]))
(def ^:private seen-shape
  (s/keys :req-un [:shiftlefter.denials.record.seen/outcome]
          :opt-un [:shiftlefter.denials.record.seen/answer
                   :shiftlefter.denials.record.seen/grade
                   :shiftlefter.denials.record.seen/first-seen-ms
                   :shiftlefter.denials.record.seen/settled-ms
                   :shiftlefter.denials.record.seen/elapsed-ms
                   :shiftlefter.denials.record.seen/visible-after-ms
                   :shiftlefter.denials.record.seen/window-ms
                   :shiftlefter.denials.record.seen/page-settled-ms
                   :shiftlefter.denials.record.seen/looked-for-ms
                   :shiftlefter.denials.record.seen/cycle-ms
                   :shiftlefter.denials.record.seen/looks
                   :shiftlefter.denials.record.seen/flash
                   :shiftlefter.denials.record.seen/first-url
                   :shiftlefter.denials.record.seen/last-url
                   :shiftlefter.denials.record.seen/on-page
                   :shiftlefter.denials.record.seen/unclassified
                   :shiftlefter.denials.record.seen/reason
                   :shiftlefter.denials.record.seen/refusal
                   :shiftlefter.denials.record.seen/text
                   :shiftlefter.denials.record.seen/error]))
(s/def ::seen
  (s/with-gen
    (s/and seen-shape
           (fn [{:keys [outcome answer unclassified reason error]}]
             (case outcome
               :named (some? answer)
               :unclassified (some? unclassified)
               :not-reached (some? reason)
               :unobserved (some? error))))
    #(with-spares seen-shape
       {:answer (s/gen :shiftlefter.denials.record.seen/answer)
        :unclassified (s/gen :shiftlefter.denials.record.seen/unclassified)
        :reason (s/gen :shiftlefter.denials.record.seen/reason)
        :error (s/gen :shiftlefter.denials.record.seen/error)}
       repair-seen)))

(def ^:private check-shape
  (s/keys :req-un [:shiftlefter.denials.record.check/check
                   :shiftlefter.denials.record.check/subject
                   :shiftlefter.denials.record.check/interface
                   ::expected
                   :shiftlefter.denials.record.check/expected-from
                   :shiftlefter.denials.record.check/expected-at]
          :opt-un [:shiftlefter.denials.record.check/page
                   :shiftlefter.denials.record.check/door
                   :shiftlefter.denials.record.check/control
                   :shiftlefter.denials.record.check/on-page
                   :shiftlefter.denials.record.check/proves
                   :shiftlefter.denials.record.check/revisit
                   :shiftlefter.denials.record.check/nobody-let-in
                   ::seen
                   :shiftlefter.denials.record.check/verdict
                   :shiftlefter.denials.record.check/vacuous
                   :shiftlefter.denials.record.check/caveat
                   :shiftlefter.denials.record.check/corroborated
                   :shiftlefter.denials.record.check/not-corroborated]))
(s/def ::check
  (s/with-gen
    (s/and check-shape
           (fn [{:keys [check page control seen verdict]}]
             (and (if (contains? #{:allowed :denial} check)
                    (and (some? page) (nil? control))
                    (and (some? control) (nil? page)))
                  (= (some? seen) (some? verdict)))))
    #(with-spares check-shape
       {:page (s/gen :shiftlefter.denials.record.check/page)
        :control (s/gen :shiftlefter.denials.record.check/control)
        :verdict (s/gen :shiftlefter.denials.record.check/verdict)}
       repair-check)))
(s/def ::checks (s/coll-of ::check :kind vector?))

;; timing
(s/def :shiftlefter.denials.record.timing/deadline-ms number?)
(s/def :shiftlefter.denials.record.timing/interval-ms number?)
(s/def :shiftlefter.denials.record.timing/settle-ms number?)
;; sl-20ek: how long a refused control is watched after its page settles
(s/def :shiftlefter.denials.record.timing/quiet-ms number?)
(s/def ::instance-timing
  (s/keys :req-un [:shiftlefter.denials.record.timing/deadline-ms
                   :shiftlefter.denials.record.timing/interval-ms
                   :shiftlefter.denials.record.timing/settle-ms
                   :shiftlefter.denials.record.timing/quiet-ms]))
(s/def ::timing (s/map-of keyword? ::instance-timing))

;; counts
(s/def ::bounds map?)
(s/def ::summary map?)
(s/def :shiftlefter.denials.record.result/exit-code matrix-exit-codes)
(s/def ::result (s/keys :req-un [:shiftlefter.denials.record.result/exit-code]))
(s/def ::warnings (s/coll-of map? :kind vector?))
(s/def ::errors (s/coll-of map? :kind vector?))

;; sl-pr19: the gaps known before the run (`planner/gaps`)
(s/def :shiftlefter.denials.record.gap/subject keyword?)
(s/def :shiftlefter.denials.record.gap/interfaces (s/coll-of keyword? :kind vector? :min-count 1))
(s/def :shiftlefter.denials.record.gap/kind gap-kinds)
(s/def :shiftlefter.denials.record.gap/checks pos-int?)
(s/def :shiftlefter.denials.record.gap/wears keyword?)
(s/def :shiftlefter.denials.record.gap/recipe string?)
(s/def :shiftlefter.denials.record.gap/persona keyword?)
(s/def ::gap
  (s/keys :req-un [:shiftlefter.denials.record.gap/subject
                   :shiftlefter.denials.record.gap/interfaces
                   :shiftlefter.denials.record.gap/kind
                   :shiftlefter.denials.record.gap/checks]
          :opt-un [:shiftlefter.denials.record.gap/wears
                   :shiftlefter.denials.record.gap/recipe
                   :shiftlefter.denials.record.gap/persona]))
(s/def ::gaps (s/coll-of ::gap :kind vector?))

(def ^:private section-shape
  (s/keys :req-un [::status]
          :opt-un [::group ::reason ::text ::bounds ::timing ::sessions ::pages ::controls
                   ::checks ::summary ::gaps ::result ::warnings ::errors ::error ::class ::frames]))
(s/def ::section
  (s/with-gen
    (s/and section-shape
           (fn [{:keys [status reason text checks sessions result bounds frames]}]
             (case status
               :planned (and (some? bounds) (nil? result) (nil? reason)
                             (every? #(= :planned (:status %)) (remove #(= :unprovisionable (:status %)) sessions))
                             (not-any? :verdict checks))
               :ran (and (some? bounds) (some? result) (nil? reason)
                         (not-any? #(= :planned (:status %)) sessions)
                         (every? :verdict checks))
               :skipped (and (= :filter reason) (string? text) (nil? bounds))
               :not-run (and (contains? #{:group-did-not-run :group-skipped :group-planning-failed} reason)
                             (string? text) (nil? bounds))
               :aborted (and (= :exception reason) (string? text) (some? bounds) (nil? result)
                             (vector? frames) (not-any? :verdict checks)))))
    #(with-spares section-shape
       {:bounds (s/gen ::bounds)
        :result (s/gen ::result)
        :text (s/gen ::text)
        :frames (s/gen ::frames)
        :not-run-reason (gen/elements [:group-did-not-run :group-skipped :group-planning-failed])}
       repair-section)))

(defn valid?
  "True when `section` conforms to `::section`."
  [section]
  (s/valid? ::section section))

(defn explain
  "`s/explain-str` for a section — what a test prints when `valid?` is false."
  [section]
  (s/explain-str ::section section))

;; -----------------------------------------------------------------------------
;; Projection
;; -----------------------------------------------------------------------------

(defn- check-kind [{:keys [check expected]}]
  (case check
    :allowed :allowed
    :denial :denial
    :presence (if (= :present expected) :shown :refusal)))

(defn- check-record
  "One plan check (or one judged result) as the record spells it."
  [{:keys [cell door on-page expected expected-from expected-at proves revisit nobody-let-in
           seen verdict vacuous caveat corroborated not-corroborated] :as c}]
  (let [kind (check-kind c)
        control? (contains? #{:shown :refusal} kind)]
    (cond-> {:check kind
             :subject (:subject cell)
             :interface (:interface cell)
             :expected expected
             :expected-from expected-from
             :expected-at expected-at}
      (not control?) (assoc :page (:region cell) :door (:path door))
      control? (assoc :control (:element cell) :on-page on-page)
      proves (assoc :proves proves)
      revisit (assoc :revisit true)
      ;; S22 (sl-tf6n): a denial at an address no declared type is let into
      nobody-let-in (assoc :nobody-let-in true)
      seen (assoc :seen seen)
      verdict (assoc :verdict verdict)
      vacuous (assoc :vacuous vacuous)
      caveat (assoc :caveat caveat)
      corroborated (assoc :corroborated corroborated)
      not-corroborated (assoc :not-corroborated not-corroborated))))

(defn- line-record [{:keys [page control? any? recognition landmark allowed denied]}]
  (if control?
    {:control page :any? (boolean any?) :allowed allowed :denied denied}
    (cond-> {:page page :recognition recognition :any? (boolean any?) :allowed allowed :denied denied}
      landmark (assoc :landmark landmark))))

(defn- known-unprovisionable
  "sl-pr19: the `:unprovisionable` the executor will give this declared
   session, read off the plan's `:gaps` (a costume, a costume layer, a
   recipe acting as a wearing persona), or nil."
  [gaps {:keys [subject interface]}]
  (some (fn [{:keys [kind interfaces persona wears] :as g}]
          (when (and (= subject (:subject g)) (not= :no-session kind) (some #{interface} interfaces))
            (cond-> {:kind kind} persona (assoc :persona persona :wears wears))))
        gaps))

(defn- planned-sessions
  "The dry run's session rows: every declared session `:planned` — or
   `:unprovisionable`, with the executor's kind, when it is a gap known
   before the run (sl-pr19) — and every type with no session anywhere an
   `:unprovisionable` row of its own (as the executor adds them, so both
   halves agree)."
  [plan]
  (into (mapv #(if-let [u (known-unprovisionable (:gaps plan) %)]
                 (assoc % :status :unprovisionable :unprovisionable u)
                 (assoc % :status :planned))
              (:session-rows plan))
        (for [t (planner/sessionless-types plan)]
          {:subject t :interface nil :status :unprovisionable
           :unprovisionable {:kind :no-session}})))

(defn- ran-sessions [run]
  (mapv #(dissoc % :timings) (:sessions run)))

(defn- plan-half [plan group timing]
  (let [lines (:matrix plan)]
    {:group group
     :bounds (:bounds plan)
     :timing timing
     :pages (mapv line-record (remove :control? lines))
     :controls (mapv line-record (filter :control? lines))
     :summary (:summary plan)
     :gaps (vec (:gaps plan))
     :warnings (vec (:warnings plan))
     :errors (vec (:errors plan))}))

(defn section
  "THE RECORD. `:plan` is the planner's output; `:run` the executor's
   result (nil on a dry run); `:group` the setup group the matrix runs or
   would run inside; `:timing` per instance (the executor's `:timings` on a
   live run, computed over the config on a dry run). Checked against
   `::section` before it is returned (sl-5a31): a record that does not fit
   throws :denials/record-invalid."
  [{:keys [plan run group timing]}]
  (let [timing (or timing (:timings run))
        built (if run
                (-> (plan-half plan group timing)
                    (assoc :status :ran
                           :sessions (ran-sessions run)
                           :checks (mapv check-record (:results run))
                           :result (assoc (:summary run) :exit-code (:exit-code run))))
                (-> (plan-half plan group timing)
                    (assoc :status :planned
                           :sessions (planned-sessions plan)
                           :checks (mapv check-record (:cells plan)))))]
    ;; sl-5a31: the one writer checks its own spec — a record a consumer
    ;; validating against ::section would reject is a framework bug, and
    ;; fails loudly here (exit 3) instead of reaching the reports. (A bare
    ;; class name was one: the loader refuses it now.)
    (when-not (valid? built)
      (throw (ex-info (str "the derived-denials record does not fit its own spec — a ShiftLefter bug: "
                           (explain built))
                      {:type :denials/record-invalid
                       :explain (s/explain-data ::section built)})))
    built))

(def skipped-text "matrix skipped by filter (--skip-denials)")

(defn skipped
  "`--skip-denials`: no plan was built, no browser opened."
  [group]
  {:status :skipped :group group :reason :filter :text skipped-text})

(defn not-run
  "Tower's pin P3b on sl-5ns1: the matrix's setup group never reached its
   checks. `reason` is one of `reasons`; the text is the console sentence."
  [group reason]
  {:status :not-run :group group :reason reason
   :text (str "setup group " (pr-str group) " "
              (case reason
                :group-did-not-run "did not run"
                :group-skipped "was skipped before it started"
                :group-planning-failed "never reached its scenarios (its :start or planning failed)")
              " — nothing demonstrated, nothing counted")})

(def frame-limit
  "How many frames of a throw's stack the record keeps (Tower's R1 on
   sl-beaw: about eight)."
  8)

(defn- frame-record [^StackTraceElement f]
  {:class (.getClassName f)
   :method (.getMethodName f)
   :line (let [n (.getLineNumber f)] (when (pos? n) n))})

(defn shiftlefter-frame?
  "A frame of ShiftLefter's own code."
  [{:keys [class]}]
  (boolean (and class (.startsWith ^String class "shiftlefter."))))

(defn frames
  "The top of a throw's stack as `[{:class :method :line} …]`, at most
   `frame-limit` frames — and ShiftLefter's own frames never trimmed
   away: when none of the top frames is ours, the first one that is
   follows them, so the reader always sees where in the framework the
   throw passed (R1)."
  [^Throwable t]
  (let [all (mapv frame-record (.getStackTrace t))
        top (vec (take frame-limit all))]
    (if (or (some shiftlefter-frame? top) (not-any? shiftlefter-frame? all))
      top
      (conj top (first (filter shiftlefter-frame? all))))))

(defn first-shiftlefter-frame
  "The first frame of ShiftLefter's own code in `frames`, or the first
   frame, or nil."
  [frames]
  (or (first (filter shiftlefter-frame? frames)) (first frames)))

(defn frame-text
  "`shiftlefter.denials.executor$run_session.invoke (line 123)` — one
   frame as the reports print it."
  [{:keys [class method line]}]
  (when class
    (str class "." method (when line (str " (line " line ")")))))

(defn abort-record
  "`{:error :class :frames}` for a throw — a session's `:aborted` (the
   executor adds `:at`) and the record-level case's own keys."
  [^Throwable t]
  {:error (or (ex-message t) (.getName (class t)))
   :class (.getName (class t))
   :frames (frames t)})

(defn aborted
  "The executor threw OUTSIDE any session (a session that dies is a row of
   its own, `:status :aborted`, inside a `:ran` record). The plan half is
   kept so the reader knows what was planned; exit 4 (R10: degraded — the
   measurement was never made)."
  [{:keys [plan group timing]} ^Throwable t]
  (let [{:keys [error class frames]} (abort-record t)]
    (-> (plan-half plan group timing)
        (assoc :status :aborted
               :reason :exception
               :sessions (planned-sessions plan)
               :checks (mapv check-record (:cells plan))
               :error error
               :class class
               :frames frames
               :text (str "the matrix threw before any result was recorded: " class ": " error
                          (when-let [f (first-shiftlefter-frame frames)]
                            (str " — in " (frame-text f))))))))

;; -----------------------------------------------------------------------------
;; Reading the record (what every view asks)
;; -----------------------------------------------------------------------------

(defn control-check? [{:keys [check]}]
  (contains? #{:shown :refusal} check))

(defn subject-of
  "The check's page or control — what the console's first column prints."
  [{:keys [page control]}]
  (or control page))

(defn exit-code
  "The matrix's own exit code off the record: the run's, or 4 for an
   aborted record, or 0 when nothing ran (planned, skipped, not run)."
  [{:keys [status result]}]
  (case status
    :ran (:exit-code result)
    :aborted 4
    0))

(defn counts
  "`{:checks n :sessions m}` for the running notice."
  [plan]
  {:checks (count (remove :revisit (:cells plan)))
   :sessions (count (:session-rows plan))})
