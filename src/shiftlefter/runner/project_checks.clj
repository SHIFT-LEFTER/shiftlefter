(ns shiftlefter.runner.project-checks
  "The project checks that need no feature file — group 1 of sl-decs — as
   ONE function both the dry run (and every run) and `sl orient` call
   (sl-aeyv, the Chair 11-24). orient kept its own list of what to load and
   drifted: it never loaded hooks.clj or expectations.edn, so it said a
   project was fine where `sl run --dry-run` exited 2.

   The minimal shared call for 0.5.8: hooks.clj and expectations.edn (its
   read, the strict glossary load, its lints, the :circumstance, the
   settle-timing rule and the plan's own errors). Config, glossaries,
   intents, step files and setup.clj each already had one loader both
   surfaces call. The full registry of check groups is sl-decs (0.5.9).

   `project-files` FINDS; each caller reports in its own channel — the
   runner's stages print and exit 2 as before, the projection turns each
   error into a diagnostic."
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [shiftlefter.denials.circumstance :as circumstance]
            [shiftlefter.denials.executor :as executor]
            [shiftlefter.denials.expectations :as expectations]
            [shiftlefter.denials.planner :as planner]
            [shiftlefter.runner.hooks :as hooks]
            [shiftlefter.stepengine.macros :as macros]
            [shiftlefter.svo.glossary :as glossary]
            [shiftlefter.text :as text]))

(defn settle-timing-errors
  "sl-s6lj, sl-4dih (the Chair's ruling, 11-25): one planning error per :web
   instance whose effective :settle-ms leaves no room to arrive and hold —
   it must be at most `deadline-ms - 3 * interval-ms` (the executor's own
   timing ladder). An answer that first appears at the second look must
   still hold for one settle time inside the deadline, with a look to land
   on; a settle time within a few intervals of the deadline passed the old
   below-the-deadline rule and could only end 'never settled'."
  [config config-path]
  (vec
   (for [[k v] (:interfaces config)
         :when (= :web (:type v))
         :let [{:keys [deadline-ms settle-ms interval-ms]}
               (executor/timings {:interfaces (:interfaces config) :timing (:timing config)} k)]
         :when (and (number? deadline-ms) (number? settle-ms) (number? interval-ms)
                    (> settle-ms (- deadline-ms (* 3 interval-ms))))]
     {:type :config/settle-leaves-no-room
      :message (str ":timing :settle-ms " settle-ms " leaves no room on " (name k)
                    ": with :deadline-ms " deadline-ms " and :interval-ms " interval-ms
                    " it must be at most " (- deadline-ms (* 3 interval-ms))
                    " (deadline - 3 x interval) — an answer that appears at the second look"
                    " could never hold for settle-ms before the deadline. Lower :settle-ms"
                    " or raise :deadline-ms")
      :def-site (cond-> {} config-path (assoc :file config-path))})))

;; -----------------------------------------------------------------------------
;; sl-03z2: a subjects glossary that loads EMPTY
;; -----------------------------------------------------------------------------

(defn- read-edn-quietly [path]
  (try (edn/read-string (slurp (str path))) (catch Exception _ ::unreadable)))

(defn- subjects-empty-error
  "sl-03z2: expectations.edn names subject types, and the subjects
   glossary loaded with none — a misspelt top-level key (`{:subject …}`) or
   a misnamed file (`subject.edn`). ONE error naming the glossary and the
   likely fix, instead of one `known: []` line per name the file uses
   (sl-p6g1 made a glossary that FAILS to load its own error; this is the
   one that loads empty)."
  [config project-context]
  (let [path (get-in config [:glossaries :subjects])
        root (:config-root project-context)
        site (fn [f] (cond-> {} f (assoc :file (str f))))]
    (if path
      (let [data (read-edn-quietly path)
            top (when (map? data) (vec (filter keyword? (keys data))))
            near (when (seq top) (text/suggest-similar :subjects top 2))]
        {:type :glossary/subjects-empty
         :message (str "the subjects glossary " path " declares no subject types, and"
                       " expectations.edn names them"
                       (if (and near (not= :subjects near))
                         (str " — its top-level key is " (pr-str near) "; did you mean :subjects?")
                         " — subject types go under :subjects ({:subjects {:user {…}}})"))
         :def-site (site path)})
      (let [dir (when root (fs/path root "glossary"))
            files (when (and dir (fs/directory? dir))
                    (sort (map (comp str fs/file-name) (fs/glob dir "*.edn"))))
            near (when (seq files) (text/suggest-similar "subjects.edn" (vec files) 3))]
        {:type :glossary/subjects-empty
         :message (str "no subjects glossary loaded, and expectations.edn names subject types"
                       (if near
                         (str " — found " (str (fs/path "glossary" near))
                              "; did you mean subjects.edn? (the conventional name is"
                              " glossary/subjects.edn, or set [:glossaries :subjects])")
                         (str " — declare them in glossary/subjects.edn, or set"
                              " [:glossaries :subjects]")))
         :def-site (site (when (and dir near) (fs/path dir near)))}))))

;; -----------------------------------------------------------------------------
;; The two files
;; -----------------------------------------------------------------------------

(defn hooks-file
  "hooks.clj sibling-of-config (sl-esq): nil when there is none, else
   `{:ok registry :path p}` or `{:error e}` (malformed, duplicate names, a
   load that threw — `hooks/load-hooks`)."
  [project-context config]
  (when-let [hooks-path (hooks/find-hooks-file project-context)]
    (let [{:keys [ok error path]} (hooks/load-hooks hooks-path config)]
      (if error {:error error} {:ok ok :path path}))))

(defn expectations-file
  "expectations.edn sibling-of-config (sl-lqhv): nil when there is none,
   else one of
   - `{:error e :kind :read}`     — the reader refused the file;
   - `{:error e :kind :glossary}` — the glossary did not load (sl-p6g1) or
                                    loaded with no subject types (sl-03z2);
   - `{:errors [..] :kind :lint}` — the file's lints, the :circumstance,
                                    the settle rule, the plan's own errors;
   - `{:ok {:expectations :glossary :circumstance :persona-wears} :plan p}`.
   `ctx`: `{:intents <loaded or nil> :relativize f}`."
  [project-context config {:keys [intents relativize]}]
  (when-let [path (expectations/find-file project-context)]
    (let [read (expectations/read-file path)
          config-path (:config-path project-context)]
      (if (:error read)
        {:error (:error read) :kind :read}
        (let [g-result (glossary/load-all-glossaries-strict (:glossaries config))]
          (cond
            ;; sl-p6g1 (Chair 11-20): a glossary that does not load is a
            ;; planning error AT ONCE, with its own words and file
            (:error g-result)
            {:error (:error g-result) :kind :glossary}

            (empty? (get-in g-result [:ok :subjects]))
            {:error (subjects-empty-error config project-context) :kind :glossary}

            :else
            (let [glossary (:ok g-result)
                  macros-enabled? (boolean (get-in config [:runner :macros :enabled?]))
                  registry (when macros-enabled?
                             (:registry (macros/load-registries
                                         (get-in config [:runner :macros :registry-paths] []))))
                  circ (circumstance/canonicalize (:circumstance config))
                  ;; sl-d7ob (b): login recipes that act as a costume-wearing
                  ;; persona — a gap known before the run (sl-pr19)
                  persona-wears (expectations/persona-wears-recipes glossary registry)
                  {:keys [errors]} (expectations/validate
                                    (:ok read)
                                    {:intents intents
                                     :glossary glossary
                                     :interfaces (:interfaces config)
                                     :costumes (:costumes config)
                                     :macro-registry registry
                                     :macros-enabled? macros-enabled?})
                  errors (cond-> (vec errors)
                           (:error circ)
                           (conj (assoc (:error circ) :def-site {:file config-path}))
                           ;; sl-s6lj, sl-4dih: a settle time with no room
                           ;; below the deadline could never name a visit
                           true
                           (into (settle-timing-errors config config-path)))
                  ;; sl-5ns1 (S13 as amended): the PLAN's own errors, only
                  ;; when the file itself is clean (the plan needs a valid file)
                  the-plan (when-not (seq errors)
                             (planner/plan {:glossary glossary
                                            :intents intents
                                            :interfaces (:interfaces config)
                                            :costumes (:costumes config)
                                            :expectations (:ok read)
                                            :circumstance (:ok circ)
                                            :relativize (or relativize identity)
                                            :persona-wears persona-wears}))
                  errors (into errors (:errors the-plan))]
              (if (seq errors)
                {:errors errors :kind :lint}
                {:ok {:expectations (:ok read)
                      :glossary glossary
                      :circumstance (:ok circ)
                      :persona-wears persona-wears}
                 :plan the-plan}))))))))

(defn project-files
  "THE group-1 check (sl-aeyv): hooks.clj and expectations.edn, once, for
   the dry run, the run and `sl orient` alike. Returns `{:hooks h
   :expectations x :errors [..]}` — `h` per `hooks-file`, `x` per
   `expectations-file`, `:errors` every error in the order a run reports
   them (hooks.clj first), each tagged `:check` (:hooks or :expectations)."
  [project-context config ctx]
  (let [h (hooks-file project-context config)
        x (expectations-file project-context config ctx)]
    {:hooks h
     :expectations x
     :errors (vec (concat (when-let [e (:error h)] [(assoc e :check :hooks)])
                          (when-let [e (:error x)] [(assoc e :check :expectations)])
                          (map #(assoc % :check :expectations) (:errors x))))}))
