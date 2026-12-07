(ns shiftlefter.runner.schedule
  "Plan-level scheduling facet (sl-q9wp).

   Computes `{:serial? true :reason :tag|:costume|:cdp-attach|:shared-impl}` per compiled
   plan and attaches it as `:plan/schedule` (an additive key — the plan is
   unchanged otherwise). The scheduler in exec/cleanup.clj consumes only
   `:serial?`; the reason codes exist for the auto-serial notice line and for
   humans reading envelopes.

   Five producers, one facet:

   - `:tag` — the scenario carries @serial. Read through the tag-disposition
     seam (the ONLY namespace that reads :pickle/tags).
   - `:costume` — the plan provisions a persistent capability (a bound step's
     SVO carries :wears). One authed Chrome cannot host two WebDriver
     sessions, and the one-wearer guard is per-scenario ctx — it cannot see
     across parallel scenarios. Persistence is DERIVED, not declared: there
     is no persistent flag on the plan, so this is the plan-visible signal.
   - `:cdp-attach` (sl-xh38) — the plan touches an interface whose :config
     has `:cdp-endpoint`: it attaches to ONE running app, and two scenarios
     at once would act in the same app window. The one-user guard is
     per-scenario ctx, like the one-wearer guard.
   - `:shared-impl` — the plan touches an interface configured
     `:shared-impl? true` (e.g. SMS). Cross-scenario isolation for shared
     impls rests on :sms/scenario-start-ts acting as a time fence, which
     only holds when scenario wall-clock windows never overlap.
   - `[:hook <name>]` (sl-esq) — the plan carries a resolved hook registered
     {:requires-serial true}. The flagship Before class (data reset/seed)
     IS the shared-state hazard; the hook owns it, so its declaration
     suffices — no co-tagging demanded. Requires :plan/hooks to be attached
     BEFORE this facet (compile-suite-stage orders it so).

   Precedence :tag > :hook > :costume > :cdp-attach > :shared-impl — first match wins
   (explicit declarations before inferred sources). A scenario matching
   several reasons is serialized once; the reason is cosmetic.

   At :max-parallel 1 (or unset) the facet is inert: the scheduler runs
   every plan inline in plan order and never reads it."
  (:require [clojure.spec.alpha :as s]
            [shiftlefter.runner.tag-disposition :as tagd]
            [shiftlefter.stepengine.exec.provisioning :as prov]))

(defn plan-schedule
  "The scheduling facet for one compiled plan, or nil when the plan is free
   to run on the pool. `interfaces` is the config :interfaces map."
  [plan interfaces]
  (or (:schedule (tagd/disposition nil (:plan/pickle plan)))
      (when-let [h (first (filter :requires-serial (:plan/hooks plan)))]
        {:serial? true :reason [:hook (:name h)]})
      (let [targets (prov/collect-provisioning-targets plan)]
        (cond
          (some :wears targets)
          {:serial? true :reason :costume}

          ;; sl-xh38: an interface that attaches to ONE running app.
          (some #(let [cfg (get-in interfaces [(:interface %) :config])]
                   (and (map? cfg) (contains? cfg :cdp-endpoint)))
                targets)
          {:serial? true :reason :cdp-attach}

          (some #(get-in interfaces [(:interface %) :shared-impl?]) targets)
          {:serial? true :reason :shared-impl}

          :else nil))))

(s/fdef plan-schedule
  :args (s/cat :plan map? :interfaces (s/nilable map?))
  :ret (s/nilable ::tagd/schedule))

(defn attach-schedules
  "Assoc :plan/schedule onto each plan whose facet is non-nil. Plans without
   a facet are returned untouched (no nil-valued key)."
  [plans interfaces]
  (mapv (fn [plan]
          (if-let [facet (plan-schedule plan interfaces)]
            (assoc plan :plan/schedule facet)
            plan))
        plans))

(defn auto-serial-counts
  "How many plans each AUTO gate serialized: {:costume N :cdp-attach N
   :shared-impl N :hook N}, keys present only when positive. @serial (:tag) is deliberate
   user intent, not an auto gate, so it is excluded — the notice line (DP1)
   reports only what the runner decided on the user's behalf. [:hook name]
   reasons (sl-esq) count under :hook."
  [plans]
  (->> plans
       (keep (comp :reason :plan/schedule))
       (keep #(cond
                (#{:costume :cdp-attach :shared-impl} %) %
                (and (vector? %) (= :hook (first %))) :hook
                :else nil))
       frequencies))
