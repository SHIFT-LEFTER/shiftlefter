(ns shiftlefter.denials.planner
  "The derived-denials PLANNER — a pure function from the glossaries, the
   config's interfaces and costumes, and the expectations file to the
   checks a run would make (sl-lqhv, stage 1 of the lane A groom on
   sl-64yh, rulings R1–R12 in notes/derived-denials-groom-2026-10-26.md;
   re-based on a DECLARED allowed set by sl-xl0c and given the proving
   pages, the bracket order, the keyed session, the costume layer and the
   landmark grade by sl-snuc — stage 2 sitting rulings S1–S11 in
   notes/derived-denials-stage2-sitting-2026-11-13.md). Nothing here
   executes, provisions or classifies: that is stage 2 (sl-nmrc).

   ## What a check is (R1, R2, R4, S2)

   One observation: a subject of a declared TYPE arrives at a PAGE by a
   declared DOOR and what happens is classified. Identity =
   `(page-or-element, subject type, interface INSTANCE, door kind, object)`
   with the object slot present and nil in this release (R1 — the object
   axis, sl-uu0z, fills it later). Doors are DIRECT only: the page's
   `:location` path on each web interface instance it names (R4). Two
   kinds share one record shape: an ALLOWED check (`:expected :allowed`:
   arrive, expect the page recognized) and a DENIAL check (`:expected` a
   class or a declared set of classes). PRESENCE checks are the control
   kind — \"is this control rendered for this subject\" — affordance-grade
   evidence, said so.

   ## Controls (S18, sl-ilq3; looked for where S19 says)

   A dotted key in `:allowed` (`\"Nav.newArticle\" #{:member}`) is a
   CONTROL line. For every web instance the control binds on and every
   type that exists there: a SHOWN check for the types listed
   (`:check :presence :expected :present :expected-from :allowed`) and a
   refusal check for the rest — the `:cells` element row naming that
   control and type when there is one (`:expected-from :cell`), else the
   file's `:default :element` (`:expected-from :element-default`; the
   per-subject `:defaults` are page answers and never reach a control). A
   `:cells` element row for a control `:allowed` does not list is the hand
   form, enumerated as before. Every presence check carries `:on-page`
   (`stamp-on-page`). A type listed for a control whose own page (a region
   with a door on that instance) denies it is a PLANNING ERROR naming both
   lines (`:expectations/control-on-denied-page`); a control of a region
   with no door (a shared header) is exempt.

   ## Who is allowed (S3, S4)

   DECLARED, in the file's page-keyed `:allowed` section, and nowhere
   else: a set of subject types, `:any` (every declared type), or `#{}`
   (no allowed type). The planner never reads a scenario: the suite's
   subject labels describe the environment, not the system's view of the
   session (the sitting's chunk 1), so deriving ownership from them
   mis-credits logins, registrations and role inclusion. R3 is
   superseded.

   ## Enumeration (S1, S2, R6, E1)

   For every page `:allowed` mentions, with ≥1 non-parametric door, on
   each instance the page has a door on, for EVERY declared subject type:
   an allowed check when the type is in the set, else a denial check
   whose `:expected` is the cell row (set subjects match by membership;
   an `:interface`-pinned row beats an unpinned one), else the per-subject
   default, else the global default. Plus one presence check per
   `:element` row and type it names. A page with a literal door that
   `:allowed` never mentions is UNMEASURED: no checks, named in the
   bounds, a warning, never a failure (S1). A page whose every door is
   parametric (`/article/:slug`) yields none and is counted
   `:underivable-no-instance`, mentioned or not. An unprovisionable
   type's checks still enumerate — the plan is honest about what exists —
   and the type is named in the bounds. `:exception-cells` counts every
   denial a human graded (a row or a per-subject default) plus the
   presence rows — the allowed lines are the policy, not exceptions —
   beside the totals.

   ## Recognition (S11)

   A region is RECOGNIZED when its address matches and its declared
   `:landmark` (one of its own elements, or a set) is visible; with no
   landmark, by address alone — a weaker grade that cannot prove. The
   grade is per DOOR: a door is `:landmark` grade only when every landmark
   element has a binding for the door's interface, else `:address-only`
   (not an error). Every direct check and every matrix line carries it.

   ## Subject sessions (R6, S9, S10)

   Read from the subjects glossary, type level, KEYED BY INTERFACE: the
   key is a configured instance name or a type (its default instance, by
   the binder's rule — `config/instance-named`); the value is
   `{:auth :none | {:macro \"name\"} | {:fn my.ns/login} | :costume}`.
   `:wears` stays on the type and is a LAYER — the profile the browser
   would start from — that says nothing about login by itself (the
   check's `:session` carries both). In 0.5.8 the costume layer does not
   run: a type with `:auth :costume`, or with `:wears` beside any login, is
   UNPROVISIONABLE, and so is a type whose login recipe acts as a persona
   that wears one (sl-pr19; the costume layer arrives in 0.5.9, sl-tewr).
   A type with no `:session` is unprovisionable too, counted by name, never
   silently anonymous, and enumerated everywhere. Each is a gap KNOWN
   BEFORE THE RUN: the plan's `:gaps` (`gaps`) names it with the checks it
   costs, every surface warns about it before any browser opens and in the
   summary, and the run's exit code does not move. A session key is also the declaration of WHERE
   the type exists (pin 5): a type with sessions is enumerated only on the
   instances it names — no checks elsewhere, no stamp, no bounds line —
   and the always-printed sessions table (`:session-rows`, one row per
   type × instance with how it logs in) is where a forgotten instance
   shows. The matrix logs in as the TYPE, so a persona's own `:wears` is
   not consulted.

   ## Proving pages and the bracket (S6)

   For each (type, instance) whose session has a login (anything but
   `:auth :none`): its PROVING pages are the pages it is allowed on, at
   landmark grade, where EVERY `:auth :none` type on the same instance has
   a denial check — the proof is the difference between the two checks
   already in the plan. `:cells` is ordered SESSION-major (types in
   declared order, instances sorted), and a logging-in session's checks
   are bracketed: one proving page first (the login took), its denial and
   presence checks, its remaining allowed pages, a proving page last (the
   session survived). A session with one proving page visits it again at
   the end: a closing record of the same identity flagged `:revisit true`,
   carrying everything a check carries (the executor judges it), excluded
   from every count. A logging-in session with no proving page is a
   PLANNING ERROR (S13 as amended, sl-5ns1): `:errors` names the type and
   the fix (`:reason` — no anonymous type declared on the instance; pages
   that WOULD prove it with a landmark; no separating page at all), and
   the runner exits 2 before any browser opens. Anonymous and
   unprovisionable types keep file order. Two anonymous types on one
   instance that disagree at a page cannot both be right (one fresh
   browser cannot be let in and refused); that page proves nothing, and
   the disagreement is not linted here.

   Order is the file's: pages in `:allowed` order, types in the subjects
   glossary's declared order, element rows in row order; two loads print
   the same plan.

   Pure throughout; the one entry point is `plan`."
  (:require [clojure.string :as str]
            [shiftlefter.browser.url-match :as url-match]
            [shiftlefter.config :as config]
            [shiftlefter.edn-lines :as edn-lines]
            [shiftlefter.intent.loader :as loader]
            [shiftlefter.intent.resolve :as intent-resolve]))

;; -----------------------------------------------------------------------------
;; Interfaces and doors
;; -----------------------------------------------------------------------------

(defn web-instances
  "The configured interface INSTANCE keys of type :web, sorted — the only
   interface type this release probes (R4/C8)."
  [interfaces]
  (->> interfaces
       (filter (fn [[_ idef]] (= :web (:type idef))))
       (map key)
       (sort-by str)
       vec))

(defn- door-recognition
  "Pin 1 (sl-snuc): `:landmark` only when every landmark element has a
   binding for this door's interface; else `:address-only`."
  [intents region iface landmark]
  (if (and (seq landmark)
           (every? #(:ok (loader/get-binding intents region (name %) iface)) landmark))
    :landmark
    :address-only))

(defn doors
  "`{page-name [{:kind :direct :interface k :path p :parametric? b
   :recognition :landmark|:address-only :landmark #{…}|nil} …]}` for every
   intent whose `:location` names a configured web instance. Regions with
   no such key are absent (counted by name elsewhere)."
  [intents interfaces]
  (let [web (set (web-instances interfaces))]
    (into (sorted-map)
          (keep (fn [nm]
                  (let [loc (loader/get-location intents nm)
                        landmark (loader/get-landmark intents nm)
                        ds (for [k (sort-by str (keys (or loc {})))
                                 :when (contains? web k)
                                 :let [p (get-in loc [k :path])]
                                 :when (string? p)]
                             {:kind :direct :interface k :path p
                              :parametric? (boolean (url-match/parametric-path? p))
                              :recognition (door-recognition intents nm k landmark)
                              :landmark landmark})]
                    (when (seq ds) [nm (vec ds)]))))
          (:intents intents))))

(defn- component? [intents nm]
  (boolean (:reusable (loader/get-region intents nm))))

(defn- literal-doors [ds]
  (vec (remove :parametric? ds)))

;; -----------------------------------------------------------------------------
;; Subjects
;; -----------------------------------------------------------------------------

(defn subject-types
  "Every subject TYPE in the glossary, in DECLARED order — the def-site's
   file then line (types the index could not place come after, by name).
   This is the group order of the check list and the column order of
   every matrix line."
  [glossary]
  (let [sites (get-in glossary [:def-sites :subjects] {})]
    (->> (keys (:subjects glossary))
         (sort-by (fn [t]
                    (let [{:keys [file line]} (get sites t)]
                      [(if line 0 1) (str file) (or line 0) (str t)])))
         vec)))

(defn subject-sessions
  "`{type {instance {:auth :none | {:macro s} | {:fn sym} | :costume
   :wears kw?}} | :unprovisionable}` for every subject type (R6 re-shaped
   by S9/S10). A `:session` key resolves to an instance through
   `config/instance-named`; a key that resolves to nothing is dropped (the
   validator already named it). The type's `:wears` rides every instance
   the costume may belong to: the one its `:costumes` entry declares, or
   all of them when it is undeclared."
  [glossary interfaces costumes]
  (into (sorted-map-by #(compare (str %1) (str %2)))
        (map (fn [[t entry]]
               (let [entry (if (map? entry) entry {})
                     session (when (map? (:session entry)) (:session entry))
                     worn (:wears entry)
                     declared (get-in costumes [worn :interface])
                     per (into {}
                               (for [[k v] session
                                     :let [inst (:instance (config/instance-named interfaces k))]
                                     :when (and inst (map? v) (contains? v :auth))]
                                 [inst (cond-> {:auth (:auth v)}
                                         (and (keyword? worn) (or (nil? declared) (= declared inst)))
                                         (assoc :wears worn))]))]
                 [t (if (empty? per) :unprovisionable per)])))
        (:subjects glossary)))

(defn- session-for
  "The type's session on `instance`, or `:unprovisionable`."
  [sessions t instance]
  (let [s (get sessions t)]
    (if (map? s) (get s instance :unprovisionable) :unprovisionable)))

(defn- exists-on?
  "Pin 5 (sl-snuc, Chair 11-13 22:59): a session key is the declaration of
   where a user type EXISTS. A type with sessions declares the instances it
   is on and is enumerated nowhere else; a type with no session anywhere
   (`:unprovisionable`) is still enumerated everywhere, counted by name
   (R10)."
  [sessions t instance]
  (let [s (get sessions t)]
    (or (= :unprovisionable s) (contains? s instance))))

(defn session-rows
  "The always-printed sessions table (pin 5): one row per (type, instance)
   that declares a session, types in declared order, instances sorted —
   `{:subject :interface :auth :wears}`. Unprovisionable types are not
   here; they keep their bounds line."
  [types sessions]
  (vec (for [t types
             :let [s (get sessions t)]
             :when (map? s)
             k (sort-by str (keys s))]
         (merge {:subject t :interface k} (get s k)))))

(defn- login? [session] (and (map? session) (not= :none (:auth session))))
(defn- anonymous? [session] (and (map? session) (= :none (:auth session))))

;; -----------------------------------------------------------------------------
;; Expectations lookups
;; -----------------------------------------------------------------------------

(defn- rows [expectations]
  (vec (filter map? (:cells expectations))))

(defn- row-line [expectations-indexed i]
  (some-> expectations-indexed (get-in [:cells i]) meta :line))

(defn row-subjects
  "The subject types a row names: `:subject` is one keyword or a set."
  [row]
  (let [s (:subject row)]
    (cond (set? s) s (nil? s) #{} :else #{s})))

(defn- region-rows [expectations region subject]
  (keep-indexed (fn [i row]
                  (when (and (= region (:region row)) (contains? (row-subjects row) subject))
                    [i row]))
                (rows expectations)))

(defn- expected-for
  "`[value from line]` for a page × subject on `iface`: the cell row (an
   `:interface`-pinned row beats an unpinned one) > the per-subject default
   > the global default."
  [{:keys [data indexed]} region subject iface]
  (let [matching (region-rows data region subject)
        pinned (first (filter (fn [[_ row]] (= iface (:interface row))) matching))
        unpinned (first (filter (fn [[_ row]] (not (contains? row :interface))) matching))
        [i row] (or pinned unpinned)]
    (cond
      row [(:expect row) :cell (row-line indexed i)]
      (contains? (:defaults data) subject)
      [(get-in data [:defaults subject :expect]) :subject-default
       (some-> indexed (get-in [:defaults subject]) meta :line)]
      :else [(get-in data [:default :expect]) :default
             (some-> indexed :default meta :line)])))

(defn- control-key?
  "A dotted `:allowed` key is a control, not a page (S18); intent names
   never carry a dot."
  [k]
  (and (string? k) (str/includes? k ".")))

(defn- allowed-entries
  "Every `:allowed` entry in FILE order: `[[key value line] …]`. The order
   comes from the index pass (`edn-lines/key-order`) when it vouches, else
   the map's own iteration order; the line is the entry's own
   (`edn-lines/entry-lines` with the text, sl-lmdi)."
  [{:keys [data indexed content]}]
  (let [a (when (map? (:allowed data)) (:allowed data))
        order (or (edn-lines/key-order content indexed [:allowed]) (keys a))
        lines (edn-lines/entry-lines content indexed [:allowed])]
    (vec (for [k order] [k (get a k) (get lines k)]))))

(defn allowed-pages
  "The `:allowed` PAGE lines in file order: `[[page value line] …]`."
  [expectations]
  (vec (remove #(control-key? (first %)) (allowed-entries expectations))))

(defn not-checked-entries
  "S20 (sl-tf6n): the `:not-checked` lines in file order, `[{:page :reason
   :line} …]` — the pages the author declared no check for, each with its
   reason in source."
  [{:keys [data indexed content]}]
  (let [nc (when (map? (:not-checked data)) (:not-checked data))
        order (or (seq (edn-lines/key-order content indexed [:not-checked])) (keys nc))
        lines (edn-lines/entry-lines content indexed [:not-checked])]
    (vec (for [k order
               :when (string? (get nc k))]
           (cond-> {:page k :reason (get nc k)}
             (get lines k) (assoc :line (get lines k)))))))

(defn allowed-controls
  "The `:allowed` CONTROL lines in file order: `[[ref value line] …]`."
  [expectations]
  (vec (filter #(control-key? (first %)) (allowed-entries expectations))))

(defn- allowed? [value subject]
  (or (= :any value) (and (set? value) (contains? value subject))))

(defn- control-rows [expectations element subject]
  (keep-indexed (fn [i row]
                  (when (and (= element (:element row)) (contains? (row-subjects row) subject))
                    [i row]))
                (rows expectations)))

(defn- control-expected-for
  "`[value from line]` for a control × subject on `iface` (S18): the
   `:cells` element row naming both (pinned beats unpinned) > the file's
   `:default :element`. Per-subject `:defaults` are page answers and do not
   apply."
  [{:keys [data indexed]} element subject iface]
  (let [matching (control-rows data element subject)
        pinned (first (filter (fn [[_ row]] (= iface (:interface row))) matching))
        unpinned (first (filter (fn [[_ row]] (not (contains? row :interface))) matching))
        [i row] (or pinned unpinned)]
    (if row
      [(:expect row) :cell (row-line indexed i)]
      [(get-in data [:default :element]) :element-default
       (some-> indexed :default meta :line)])))

(defn- control-binds?
  "Does the control resolve statically on `interface`? The same test the
   loader's element lint runs per instance."
  [intents parsed interface]
  (nil? (intent-resolve/validate-path-static intents parsed interface)))

;; -----------------------------------------------------------------------------
;; Checks
;; -----------------------------------------------------------------------------

(defn- twin
  "The page's allowed types in declared order — whose allowed checks are
   the twins of every denial there."
  [value types]
  {:subjects (vec (filter #(allowed? value %) types))})

(defn- cell-subject [c] (get-in c [:cell :subject]))
(defn- cell-region [c] (get-in c [:cell :region]))
(defn- cell-interface [c] (get-in c [:cell :interface]))

(defn- denied-of
  "The distinct (subject, expected) pairs of a page's or control's refusal
   checks, in check order, for the matrix line."
  [checks]
  (->> checks
       (map (fn [{:keys [cell expected]}]
              {:subject (:subject cell) :expected expected :interface (:interface cell)}))
       (reduce (fn [acc d]
                 (if (some #(= [(:subject %) (:expected %)] [(:subject d) (:expected d)]) acc)
                   acc
                   (conj acc d)))
               [])))

(defn checks
  "The enumeration in file order — before the bracket (`order-cells`).
   Returns `{:direct [...] :presence [...] :matrix [...]}`; `:presence`
   holds the control-line checks (S18) then the hand rows, `:matrix` the
   page lines then the control lines."
  [{:keys [glossary intents interfaces costumes expectations doors]}]
  (let [{:keys [data indexed]} expectations
        types (subject-types glossary)
        sessions (subject-sessions glossary interfaces costumes)
        pages (allowed-pages expectations)
        controls (allowed-controls expectations)
        listed (set (map first controls))
        direct
        (vec
         (for [[region value line] pages
               :let [ds (literal-doors (get doors region))]
               :when (seq ds)
               {:keys [interface path recognition landmark]} ds
               subject types
               :when (exists-on? sessions subject interface)
               :let [cell {:region region :element nil :subject subject :interface interface
                           :door :direct :object nil}
                     base {:cell cell :door {:path path} :twin (twin value types)
                           :recognition recognition :landmark landmark
                           :session (session-for sessions subject interface)
                           :proves nil}]]
           (if (allowed? value subject)
             (assoc base :check :allowed :expected :allowed :expected-from :allowed :expected-at line)
             (let [[v from l] (expected-for expectations region subject interface)]
               (cond-> (assoc base :check :denial :expected v :expected-from from :expected-at l)
                 ;; S22 (sl-tf6n): `#{}` is a claim about an ADDRESS — no
                 ;; declared type is ever let in, so the page itself is never
                 ;; seen; the mark makes every view say so
                 (= #{} value) (assoc :nobody-let-in true))))))
        ;; S18: the control lines — a SHOWN check per listed type, a
        ;; refusal check for the rest, on every instance the control binds.
        from-controls
        (vec
         (for [[ref value line] controls
               :let [parsed (:ok (intent-resolve/parse-intent-ref ref))
                     region (:intent parsed)]
               :when region
               interface (web-instances interfaces)
               :when (control-binds? intents parsed interface)
               subject types
               :when (exists-on? sessions subject interface)
               :let [base {:check :presence
                           :cell {:region region :element ref :subject subject
                                  :interface interface :door :presence :object nil}
                           :twin (twin value types)
                           :session (session-for sessions subject interface)
                           :proves nil}]]
           (if (allowed? value subject)
             (assoc base :expected :present :expected-from :allowed :expected-at line)
             (let [[v from l] (control-expected-for expectations ref subject interface)]
               (assoc base :expected v :expected-from from :expected-at l)))))
        ;; The hand form: a `:cells` element row for a control `:allowed`
        ;; does not list (a row for a listed control is its exception,
        ;; consumed above).
        from-rows
        (vec
         (for [[i row] (map-indexed vector (rows data))
               :when (and (:element row) (not (contains? listed (:element row))))
               :let [parsed (:ok (intent-resolve/parse-intent-ref (:element row)))
                     region (:intent parsed)
                     value (some (fn [[p v]] (when (= p region) v)) pages)]
               :when region
               interface (if (contains? row :interface)
                           [(:interface row)]
                           (web-instances interfaces))
               subject (filter (row-subjects row) types)
               :when (exists-on? sessions subject interface)]
           {:check :presence
            :cell {:region region :element (:element row) :subject subject
                   :interface interface :door :presence :object nil}
            :expected (:expect row)
            :expected-from :cell
            :expected-at (row-line indexed i)
            :twin (twin value types)
            :session (session-for sessions subject interface)
            :proves nil}))
        presence (into from-controls from-rows)
        matrix
        (vec
         (concat
          (for [[region value _] pages
                :let [mine (filter #(= region (cell-region %)) direct)
                      ds (literal-doors (get doors region))]
                :when (seq mine)]
            {:page region
             :any? (= :any value)
             :recognition (if (every? #(= :landmark (:recognition %)) ds) :landmark :address-only)
             :landmark (:landmark (first ds))
             :allowed (vec (filter #(allowed? value %) types))
             :denied (denied-of (filter #(= :denial (:check %)) mine))})
          (for [[ref value _] controls
                :let [mine (filter #(= ref (get-in % [:cell :element])) from-controls)]
                :when (seq mine)]
            {:page ref
             :control? true
             :any? (= :any value)
             :allowed (vec (filter #(allowed? value %) types))
             :denied (denied-of (remove #(= :present (:expected %)) mine))})))]
    {:direct direct :presence presence :matrix matrix}))

;; -----------------------------------------------------------------------------
;; Proving pages and the bracket (S6)
;; -----------------------------------------------------------------------------

(defn- proof
  "For one logging-in (type, instance): `{:subject :interface :pages
   [proving pages, file order] :would-prove [separating pages that are
   address-only] :reason nil | :no-anonymous-type | :address-only |
   :no-separating-page}`."
  [direct types sessions t k]
  (let [on-k (filter #(= k (cell-interface %)) direct)
        anon (filter #(anonymous? (session-for sessions % k)) types)
        check-at (fn [region subj]
                   (first (filter #(and (= region (cell-region %)) (= subj (cell-subject %))) on-k)))
        separating (for [c on-k
                         :when (and (= t (cell-subject c)) (= :allowed (:check c)))
                         :let [region (cell-region c)]
                         :when (and (seq anon)
                                    (every? #(= :denial (:check (check-at region %))) anon))]
                     c)
        pages-of (fn [grade] (vec (distinct (map cell-region (filter #(= grade (:recognition %)) separating)))))
        pages (pages-of :landmark)
        would (pages-of :address-only)]
    {:subject t :interface k :pages pages :would-prove would
     :reason (cond (seq pages) nil
                   (empty? anon) :no-anonymous-type
                   (seq would) :address-only
                   :else :no-separating-page)}))

(defn- proofs
  "One `proof` per (type, instance) whose session on that instance has a
   login, in group order."
  [direct types instances sessions]
  (vec (for [t types
             k instances
             :when (login? (session-for sessions t k))]
         (proof direct types sessions t k))))

(defn- bracket
  "One logging-in session's checks in S6 order: the first proving page's
   allowed check, the denial and presence checks, the remaining allowed
   checks with a proving page last — a closing `:revisit` of the first
   when the session has only one proving page."
  [mine {:keys [pages]}]
  (let [allowed-check? #(= :allowed (:check %))
        first-page (first pages)
        last-page (last pages)
        opener (first (filter #(and (allowed-check? %) (= first-page (cell-region %))) mine))
        middle (remove allowed-check? mine)
        rest-allowed (vec (remove #(= % opener) (filter allowed-check? mine)))
        closer (when (> (count pages) 1)
                 (first (filter #(= last-page (cell-region %)) rest-allowed)))
        tail (if closer
               (conj (vec (remove #(= % closer) rest-allowed)) (assoc closer :proves :last))
               (conj rest-allowed (assoc opener :proves :last :revisit true)))]
    (vec (concat [(assoc opener :proves :first)] middle tail))))

(defn- order-cells
  "`:cells` SESSION-major: for each type in declared order and instance in
   sorted order, that session's direct checks (file order) then its
   presence checks (row order), bracketed when the session logs in and has
   a proving page. Instances a presence row pins outside the web set come
   after, so no check is lost."
  [direct presence types instances by-session]
  (let [all (concat direct presence)
        extra (sort-by str (remove (set instances) (distinct (map cell-interface all))))]
    (vec
     (mapcat (fn [[t k]]
               (let [mine (filter #(and (= t (cell-subject %)) (= k (cell-interface %))) all)
                     p (get by-session [t k])]
                 (if (and p (seq (:pages p)))
                   (bracket mine p)
                   mine)))
             (for [t types k (concat instances extra)] [t k])))))

(defn- stamp-on-page
  "S19 AS ASKED (sl-5ns1; unruled by the Chair, so kept to this one fn): a
   control check names the page it is looked for on. A control whose owning
   region has a door on this instance is looked for THERE (`:on-page` = the
   region); one whose region has no door (a shared header) is looked for on
   a page the user was let into — the session's first proving page, else
   its first allowed page in plan order. nil when the session has no
   allowed page at all (the executor says so)."
  [cells doors by-session]
  (let [first-allowed (fn [t k]
                        (some #(when (and (= :allowed (:check %))
                                          (= t (cell-subject %)) (= k (cell-interface %)))
                                 (cell-region %))
                              cells))]
    (mapv (fn [c]
            (if (not= :presence (:check c))
              c
              (let [t (cell-subject c) k (cell-interface c) region (cell-region c)
                    own-door (some #(when (= k (:interface %)) %) (literal-doors (get doors region)))]
                (assoc c :on-page (if own-door
                                    region
                                    (or (first (:pages (get by-session [t k])))
                                        (first-allowed t k)))))))
          cells)))

;; -----------------------------------------------------------------------------
;; Bounds, summary, warnings
;; -----------------------------------------------------------------------------

(def interface-sentence "web UI route guards and element presence probed; the API is not")
(def object-sentence "object level: NOT tested")
(def flash-sentence
  "sl-3z0k (the Chair, 11-20 19:32): the matrix names what a page SETTLES
   as; a page shown before its refusal is recorded when a look happens to
   see it, and nothing more is claimed."
  "The matrix does not check for flashes: a page seen before its refusal is recorded when it is seen, and seeing none proves nothing; flash checks belong in explicit regression tests.")
(def scope-sentence
  "The scope line (stage 2 sitting ruling S25, sl-c809): every report
   carries it, once, in these words — the one definition the four surfaces
   and the docs are pinned to."
  "Page and control level. It shows what the page offers each user, not what the server would do if asked. It does not yet test whether one user can reach another user's data, and it does not test the API.")

(defn- exception-cells
  "E1: checks whose expectation a human graded — a denial from a row or a
   per-subject default — plus the presence rows (already checks). The
   allowed lines are the policy, not exceptions."
  [checks]
  (count (filter #(and (not= :allowed (:check %))
                       (contains? #{:cell :subject-default} (:expected-from %)))
                 checks)))

(defn- gap-kind
  "Why this release cannot run a session — the order `session/authenticated-as`
   decides in (sl-pr19), or nil when it can try. `persona-wears` maps a
   login recipe to the persona-wearing step `expectations/persona-wears-recipes`
   found in it."
  [session persona-wears]
  (cond
    (= :unprovisionable session) {:kind :no-session}
    (= :costume (:auth session)) {:kind :costume}
    (:wears session) {:kind :costume-layer :wears (:wears session)}
    :else (when-let [r (some-> (:auth session) :macro)]
            (when-let [{:keys [persona wears]} (get persona-wears r)]
              {:kind :costume-layer :recipe r :persona persona :wears wears}))))

(defn- recipes-by-name
  "`persona-wears` (`[{:type :recipe :persona :wears}]`) keyed by recipe."
  [persona-wears]
  (into {} (map (juxt :recipe identity)) persona-wears))

(defn- gap-session?
  "Is the type's session on `instance` one this release cannot run
   (`gap-kind`)? A type with no session anywhere is one on every instance."
  [sessions by-recipe t instance]
  (some? (gap-kind (session-for sessions t instance) by-recipe)))

(defn- gap-types
  "sl-lmdi (b): every type this release cannot run somewhere it is
   declared — no session anywhere, or a session that is a gap (a costume
   login, a :wears layer, a recipe acting as a wearing persona) — in type
   order. The ONE list the bounds name, the summary counts and the check
   lines' `[subject unprovisionable]` marker follows."
  [types sessions by-recipe]
  (vec (for [t types
             :let [s (get sessions t)]
             :when (or (= :unprovisionable s)
                       (some #(gap-session? sessions by-recipe t %) (keys s)))]
         t)))

(defn sessionless-types
  "The plan's types with no session anywhere (`:unprovisionable` in
   `:sessions`), in type order — the ones the executor and the dry-run
   record give a session row of their own (`:interface nil`)."
  [plan]
  (filterv #(= :unprovisionable (get-in plan [:sessions %])) (get-in plan [:bounds :unprovisionable])))

(defn gaps
  "sl-pr19 (Chair 11-21 11:05): every gap KNOWN BEFORE THE RUN — a type this
   release cannot log in — with the checks it costs. One entry per type and
   reason, in check order: `{:subject :interfaces [inst …] :kind
   :no-session|:costume|:costume-layer :checks n}`, plus `:wears`, and for a
   login recipe that acts as a costume-wearing persona `:recipe :persona`.
   `checks` are the plan's counted checks (revisits are not counted);
   `persona-wears` is `[{:type :recipe :persona :wears}]`. Pure."
  [checks persona-wears]
  (let [by-recipe (recipes-by-name persona-wears)
        rows (keep (fn [{:keys [cell session]}]
                     (when-let [g (gap-kind session by-recipe)]
                       (assoc g :subject (:subject cell) :interface (:interface cell))))
                   checks)]
    (->> rows
         (reduce (fn [acc {:keys [interface] :as g}]
                   (let [k (dissoc g :interface)]
                     (if-let [i (get-in acc [:index k])]
                       (-> acc
                           (update-in [:out i :checks] inc)
                           (update-in [:out i :interfaces] #(if (some #{interface} %) % (conj % interface))))
                       (-> acc
                           (assoc-in [:index k] (count (:out acc)))
                           (update :out conj (assoc k :interfaces [interface] :checks 1))))))
                 {:index {} :out []})
         :out)))

(defn plan
  "The derived matrix PLAN.

   Input (all data, nothing live — the planner never sees a scenario):
   - :glossary      the loaded svo glossary (subjects + their def-sites)
   - :intents       the loaded intents (`loader/load-all-intents` :ok)
   - :interfaces    the config's :interfaces map (instances)
   - :costumes      the config's :costumes map (may be nil)
   - :expectations  `{:data m :indexed m' :content s :path p}`
                    (expectations/read-file :ok)
   - :circumstance  `circumstance/canonicalize` :ok (nil = none declared)
   - :relativize    optional fn path → shorter path for the warnings
   - :persona-wears optional `expectations/persona-wears-recipes` output —
                    the login recipes that act as a costume-wearing persona
                    (sl-pr19: a gap known before the run, like the others)

   Output: `{:bounds {…} :sessions {…} :session-rows […] :proving […]
   :matrix […] :cells […] :summary {…} :warnings […] :errors […]}` —
   `:cells` in S6 order, everything else in file order; `:errors` the
   planning errors the plan itself raises (a type with a login and no
   proving page; a type shown a control on a page that denies it), which
   the runner reports as exit 2."
  [{:keys [glossary intents interfaces costumes expectations circumstance relativize persona-wears]
    :or {relativize identity}}]
  (let [ds (doors intents interfaces)
        types (subject-types glossary)
        instances (web-instances interfaces)
        sessions (subject-sessions glossary interfaces costumes)
        pages (allowed-pages expectations)
        mentioned (set (map first pages))
        controls (allowed-controls expectations)
        {:keys [direct presence matrix]}
        (checks {:glossary glossary :intents intents :interfaces interfaces :costumes costumes
                 :expectations expectations :doors ds})
        proving (proofs direct types instances sessions)
        by-session (into {} (map (fn [p] [[(:subject p) (:interface p)] p])) proving)
        cs (stamp-on-page (order-cells direct presence types instances by-session) ds by-session)
        counted (remove :revisit cs)
        located (set (keys ds))
        all-names (sort (:intents intents))
        no-door (vec (remove #(or (contains? located %) (component? intents %)) all-names))
        components (vec (filter #(and (not (contains? located %)) (component? intents %)) all-names))
        no-instance (vec (for [[region doors] ds :when (every? :parametric? doors)] region))
        ;; S20 (sl-tf6n): a page declared not checked, reason in source — no
        ;; check, no warning; printed in the bounds on every surface
        not-checked (not-checked-entries expectations)
        not-checked-pages (set (map :page not-checked))
        unmeasured (vec (for [[region doors] ds
                              :when (and (seq (literal-doors doors))
                                         (not (contains? mentioned region))
                                         (not (contains? not-checked-pages region)))]
                          region))
        no-allowed-type (vec (for [[region value _] pages
                                   :when (and (= #{} value) (seq (literal-doors (get ds region))))]
                               region))
        address-only (vec (for [[region _ _] pages
                                d (literal-doors (get ds region))
                                :when (= :address-only (:recognition d))]
                            {:page region :interface (:interface d)}))
        by-recipe (recipes-by-name persona-wears)
        unprovisionable (gap-types types sessions by-recipe)
        no-proving-page (vec (filter :reason proving))
        ;; S13 as amended (sl-5ns1, Chair 11-14 16:27): a type with a login
        ;; and no proving page is a PLANNING ERROR, named with the fix. The
        ;; runner exits 2 on these before any browser opens; the dry run
        ;; prints the same errors.
        ;; sl-lmdi (e), the Chair's F9 razor: a session this release cannot
        ;; run is a gap known before the run, warned by its gap line — the
        ;; exit code does not move. It stays a fact in the bounds.
        errors (vec (for [{:keys [subject interface reason would-prove]} no-proving-page
                          :when (not (gap-session? sessions by-recipe subject interface))]
                      {:type :expectations/no-proving-page
                       :message (str "user type " (pr-str subject) " has a login but no proving page on "
                                     (name interface) " — "
                                     (case reason
                                       :no-anonymous-type
                                       (str "no anonymous type is declared on " (name interface)
                                            "; declare one with :session {" (name interface) " {:auth :none}}")
                                       :address-only
                                       (str (str/join ", " would-prove) " would prove it: add :landmark to the intent"
                                            (when (next would-prove) "s"))
                                       (str "no page separates it from an anonymous visitor; allow it on a page"
                                            " with a :landmark that every anonymous type is denied"))
                                     " — a denial of a user never shown to be logged in proves nothing")
                       :def-site (let [{:keys [file line]} (get-in glossary [:def-sites :subjects subject])]
                                   (cond-> {}
                                     file (assoc :file (relativize (str file)))
                                     line (assoc :line line)))
                       :subject subject :interface interface :reason reason :would-prove would-prove}))
        file (relativize (:path expectations))
        section-line (some-> (:indexed expectations) :allowed meta :line)
        ;; Tower's pin P3 (sl-ilq3): a type shown a control on a page that
        ;; denies it cannot be shown it — a planning error naming both
        ;; lines. A control of a region with no door is exempt (looked for
        ;; on a page the type is let into).
        control-errors
        (->> (for [[ref value line] controls
                   :let [region (:intent (:ok (intent-resolve/parse-intent-ref ref)))
                         page-entry (some (fn [[p v l]] (when (= p region) [v l])) pages)]
                   :when page-entry
                   :let [[page-value page-line] page-entry]
                   d (literal-doors (get ds region))
                   t types
                   :when (and (exists-on? sessions t (:interface d))
                              (allowed? value t)
                              (not (allowed? page-value t)))]
               {:type :expectations/control-on-denied-page
                :message (str "control " ref " lists " (pr-str t) " as shown it, but " region
                              " denies " (pr-str t) " (line " (or page-line "?")
                              ") — a user cannot be shown a control on a page it is refused;"
                              " list " (pr-str t) " on " region " or drop it from the control")
                :def-site (cond-> {:file file} line (assoc :line line))
                :element ref :region region :subject t :page-line page-line})
             (reduce (fn [acc e]
                       (if (some #(= [(:element %) (:subject %)] [(:element e) (:subject e)]) acc)
                         acc
                         (conj acc e)))
                     []))
        glossary-site (fn [t]
                        (let [{:keys [file line]} (get-in glossary [:def-sites :subjects t])]
                          (cond-> {}
                            file (assoc :file (relativize (str file)))
                            line (assoc :line line))))
        ;; sl-tf6n, option (a) of sl-bbqb, registry-aware since sl-3j7c: a
        ;; `:wears` type whose session is on an interface whose adapter
        ;; cannot wear a costume (no :costume-attach) is a PLANNING ERROR
        ;; naming the interface and the cause — before any browser opens
        costume-errors
        (vec (for [t types
                   :let [s (get sessions t)]
                   :when (map? s)
                   [inst sess] s
                   :let [worn (:wears sess)
                         adapter (get-in interfaces [inst :adapter])]
                   :when (and (keyword? worn) (contains? (config/adapters-without-costume-attach) adapter))]
               {:type :expectations/costume-not-attachable
                :message (str "subject " (pr-str t) " wears costume " (pr-str worn) " on interface "
                              (pr-str inst) " (adapter " (pr-str adapter) ") — that adapter cannot wear a"
                              " costume (no :costume-attach); run this type on a browser interface or drop :wears")
                :def-site (glossary-site t)
                :subject t :costume worn :interface inst :adapter adapter}))
        warnings
        (vec
         (concat
          (for [region unmeasured]
            {:type :expectations/page-unmeasured
             :message (str region " has a door at "
                           (:path (first (literal-doors (get ds region))))
                           " but :allowed never mentions it — UNMEASURED; add a line"
                           " (\"" region "\" #{…}, or :any)")
             :def-site (cond-> {:file file} section-line (assoc :line section-line))
             :region region})
          (for [[region _ line] pages
                :when (not (contains? located region))]
            {:type :expectations/allowed-no-door
             :message (str ":allowed names " region ", which has no door (no :location on a web"
                           " instance) — the line is inert; nothing can arrive there")
             :def-site (cond-> {:file file} line (assoc :line line))
             :region region})
          (for [{:keys [page line]} not-checked
                :when (not (contains? located page))]
            {:type :expectations/not-checked-no-door
             :message (str ":not-checked names " page ", which has no door (no :location on a web"
                           " instance) — the line is inert; nothing could have been checked there")
             :def-site (cond-> {:file file} line (assoc :line line))
             :region page})
          (for [t types
                :let [worn (:wears (get-in glossary [:subjects t]))]
                :when (and (keyword? worn) (not (contains? (or costumes {}) worn)))]
            {:type :expectations/costume-undeclared
             :message (str "subject " (pr-str t) " wears costume " (pr-str worn)
                           " but :costumes declares no such costume — add :costumes {"
                           (pr-str worn) " {:interface <instance>}} to shiftlefter.edn so a"
                           " wrong-instance wear fails at plan time")
             :def-site (glossary-site t)
             :subject t
             :costume worn})))]
    {:bounds {:regions-no-door no-door
              :components-no-door components
              :unmeasured unmeasured
              :not-checked (mapv #(select-keys % [:page :reason]) not-checked)
              :no-allowed-type no-allowed-type
              :address-only address-only
              :underivable-no-instance no-instance
              :unprovisionable unprovisionable
              :no-proving-page no-proving-page
              :interfaces instances
              :interface-sentence interface-sentence
              :object-sentence object-sentence
              :flash-sentence flash-sentence
              :scope scope-sentence
              :circumstance circumstance}
     :sessions sessions
     :session-rows (session-rows types sessions)
     :proving proving
     :matrix matrix
     :cells cs
     :summary {:cells (count counted)
               :allowed-checks (count (filter #(= :allowed (:check %)) counted))
               :denial-checks (count (filter #(= :denial (:check %)) counted))
               :element-checks (count (filter #(= :presence (:check %)) counted))
               :control-shown-checks (count (filter #(and (= :presence (:check %)) (= :present (:expected %))) counted))
               :exception-cells (exception-cells counted)
               :unmeasured (count unmeasured)
               :not-checked (count not-checked)
               :underivable-no-instance (count no-instance)
               :unprovisionable (count unprovisionable)
               :address-only-pages (count (distinct (map :page address-only)))}
     :gaps (gaps counted persona-wears)
     :warnings warnings
     :errors (-> errors (into control-errors) (into costume-errors))}))
