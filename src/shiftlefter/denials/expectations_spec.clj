(ns shiftlefter.denials.expectations-spec
  "The expectations.edn spec (sl-s6lj, the Chair's ruling 11-20), started
   here so sl-hwfq can grow it. Two parts:

   - `::web-signature` — a refusal class's `:web` signature is a PAGE
     signature (keys from :region-visible / :url-not, or :any-of of such
     maps) or an ELEMENT signature (:element-absent / :element-disabled,
     or :any-of of such); `class-kind` names which, or :none for a class
     with no :web signature.
   - `::class-slots` — ONE whole-file spec over every slot that names a
     class: page slots (`[:default :expect]`, `[:defaults <type> :expect]`,
     a `:cells` row with :region) take page classes; control slots
     (`[:default :element]`, a `:cells` row with :element) take element
     classes; a :none class fits neither.

   The slot spec needs the file's class table, which no spec can carry, so
   it reads a PRIVATE dynamic var: the slot spec needs the class table
   bound; `class-slot-problems` binds it; don't call s/valid? on
   ::class-slots directly — unbound, its kind predicate throws (a loud
   failure, never a silent pass). Every spec under it is context-free and
   generates; ::class-slots is the one that reads the table.

   A catch worth knowing when this grows (sl-hwfq): `s/and` hands its next
   predicate the CONFORMED value, so an s/or-tagged ref arrives as
   `[:one :denied/x]`. ::class-slots wraps its shape in `s/nonconforming`
   so the kind check reads the slots as written."
  (:require [clojure.spec.alpha :as s]
            [clojure.spec.gen.alpha :as gen]))

;; -----------------------------------------------------------------------------
;; Signatures
;; -----------------------------------------------------------------------------

(def page-signature-keys #{:region-visible :url-not})
(def element-signature-keys #{:element-absent :element-disabled})

(defn- one-of-kind [ks]
  (fn [m] (and (map? m) (seq m) (every? ks (keys m)))))

(defn- any-of-kind [ks]
  (fn [m] (and (map? m) (= #{:any-of} (set (keys m)))
               (sequential? (:any-of m)) (seq (:any-of m))
               (every? (one-of-kind ks) (:any-of m)))))

(def ^:private page-samples
  [{:region-visible "Login"} {:url-not :region} {:url-not "/admin"}
   {:url-not :region :region-visible "Login"} {:any-of [{:region-visible "Login"} {:url-not :region}]}])
(def ^:private element-samples
  [{:element-absent true} {:element-disabled true} {:any-of [{:element-absent true} {:element-disabled true}]}])

(s/def ::page-signature
  (s/with-gen (s/or :one (one-of-kind page-signature-keys)
                    :any-of (any-of-kind page-signature-keys))
    #(gen/elements page-samples)))
(s/def ::element-signature
  (s/with-gen (s/or :one (one-of-kind element-signature-keys)
                    :any-of (any-of-kind element-signature-keys))
    #(gen/elements element-samples)))
(s/def ::web-signature (s/or :page ::page-signature :element ::element-signature))

(defn class-kind
  "`:page`, `:element` or `:none` for class `cls` of `classes` (the file's
   `:denial-classes`); nil for a shape neither signature takes (the
   unparseable-signature lint's)."
  [classes cls]
  (let [web (get-in classes [cls :signatures :web])]
    (if (nil? web)
      :none
      (let [c (s/conform ::web-signature web)]
        (when-not (s/invalid? c) (first c))))))

;; -----------------------------------------------------------------------------
;; The class slots
;; -----------------------------------------------------------------------------
;;
;; The SHAPE specs below are context-free: a slot names a class as a plain
;; keyword (or a set of them), so each generates on its own. The KIND check
;; lives in one place, the whole-file ::class-slots predicate — the only
;; spec that reads the bound class table.

(s/def ::class-name keyword?)
(s/def ::class-ref (s/or :one ::class-name :set (s/coll-of ::class-name :kind set? :min-count 1)))

(s/def :shiftlefter.denials.expectations-spec.default/expect ::class-ref)
(s/def :shiftlefter.denials.expectations-spec.default/element ::class-ref)
(s/def ::default (s/keys :opt-un [:shiftlefter.denials.expectations-spec.default/expect
                                  :shiftlefter.denials.expectations-spec.default/element]))

(s/def :shiftlefter.denials.expectations-spec.defaults/expect ::class-ref)
(s/def ::defaults-row (s/keys :opt-un [:shiftlefter.denials.expectations-spec.defaults/expect]))
(s/def ::defaults (s/map-of keyword? ::defaults-row))

(s/def :shiftlefter.denials.expectations-spec.row/expect ::class-ref)
(s/def :shiftlefter.denials.expectations-spec.row/region string?)
(s/def :shiftlefter.denials.expectations-spec.row/element string?)
;; :subject / :interface / :object: the row's other axes (their values are
;; the cell lints'; any? here) — named so the closed-key walk knows them.
(s/def :shiftlefter.denials.expectations-spec.row/subject any?)
(s/def :shiftlefter.denials.expectations-spec.row/interface any?)
(s/def :shiftlefter.denials.expectations-spec.row/object any?)
(s/def ::page-row (s/keys :req-un [:shiftlefter.denials.expectations-spec.row/region]
                          :opt-un [:shiftlefter.denials.expectations-spec.row/expect
                                   :shiftlefter.denials.expectations-spec.row/subject
                                   :shiftlefter.denials.expectations-spec.row/interface
                                   :shiftlefter.denials.expectations-spec.row/object]))
(s/def ::control-row (s/keys :req-un [:shiftlefter.denials.expectations-spec.row/element]
                             :opt-un [:shiftlefter.denials.expectations-spec.row/expect
                                      :shiftlefter.denials.expectations-spec.row/subject
                                      :shiftlefter.denials.expectations-spec.row/interface
                                      :shiftlefter.denials.expectations-spec.row/object]))
(s/def ::cells (s/coll-of (s/or :page ::page-row :control ::control-row) :kind vector?))

;; -----------------------------------------------------------------------------
;; The whole file's keys (sl-jigp)
;; -----------------------------------------------------------------------------
;;
;; Every key the loader reads, at every level, so `spec-keys/unknown-keys`
;; can name the rest: `:cell` for `:cells` dropped every graded row, a
;; row's `:interfce` widened it to every instance, a misspelt `:defaults`
;; dropped the per-subject defaults. Values here are any? where another
;; lint owns the shape (a signature's keys are `signature-map-problem`'s,
;; `:allowed` and `:not-checked` are maps of the file's own names).

(s/def :expectations/version any?)
(s/def :shiftlefter.denials.expectations-spec.class/desc any?)
(s/def :shiftlefter.denials.expectations-spec.signatures/web any?)
(s/def :shiftlefter.denials.expectations-spec.class/signatures
  (s/keys :opt-un [:shiftlefter.denials.expectations-spec.signatures/web]))
(s/def ::denial-class (s/keys :opt-un [:shiftlefter.denials.expectations-spec.class/desc
                                       :shiftlefter.denials.expectations-spec.class/signatures]))
(s/def ::denial-classes (s/map-of any? ::denial-class))
(s/def ::allowed any?)
(s/def ::not-checked any?)
(s/def ::file
  (s/keys :req [:expectations/version]
          :opt-un [::default ::defaults ::denial-classes ::allowed ::cells ::not-checked]))

(def ^:private ^:dynamic *classes*
  "The file's `:denial-classes` while `class-slot-problems` runs; unbound
   (::unbound) otherwise."
  ::unbound)

(defn- refs [v] (if (set? v) v [v]))

(defn misfits
  "Every class a slot of `slots` names that is DECLARED in `classes` but of
   the wrong kind: `[{:in path :class c :want :page|:element :kind k} …]`,
   `path` the slot's own (`[:default :expect]`, `[:defaults t :expect]`,
   `[:cells i :expect]`). Pure. An undeclared class, :allowed and a class
   whose signature no kind takes are left to the other lints."
  [classes slots]
  (let [check (fn [in want v]
                (for [c (refs v)
                      :when (and (keyword? c) (contains? classes c))
                      :let [kind (class-kind classes c)]
                      :when (and (contains? #{:page :element :none} kind) (not= want kind))]
                  {:in in :class c :want want :kind kind}))
        {:keys [default defaults cells]} slots]
    (vec
     (concat
      (when (contains? default :expect) (check [:default :expect] :page (:expect default)))
      (when (contains? default :element) (check [:default :element] :element (:element default)))
      (for [[t row] defaults :when (contains? row :expect)
            m (check [:defaults t :expect] :page (:expect row))]
        m)
      (for [[i row] (map-indexed vector cells)
            :when (contains? row :expect)
            m (check [:cells i :expect] (if (contains? row :element) :element :page) (:expect row))]
        m)))))

(defn- kinds-fit?
  "THE one kind check, over the whole file's class slots, against the bound
   class table. Unbound it throws."
  [slots]
  (let [classes *classes*]
    (when (= ::unbound classes)
      (throw (ex-info "the class-slot spec needs the class table bound (expectations-spec/class-slot-problems binds it); don't call s/valid? on ::class-slots directly"
                      {:type :expectations-spec/unbound})))
    (empty? (misfits classes slots))))

(s/def ::class-slots
  ;; nonconforming: the kind check reads the slots as WRITTEN (s/and would
  ;; hand it the s/or-tagged conformed refs)
  (s/and (s/nonconforming (s/keys :opt-un [::default ::defaults ::cells]))
         kinds-fit?))

(defn class-slot-problems
  "Check every class slot of `data` (the parsed expectations file) with ONE
   `s/explain-data` of ::class-slots, the class table bound. nil when every
   slot fits; else the misfits, each with its slot's own path (the
   predicate's own result: explain-data says THAT the file fails, `misfits`
   says where). Shapes the other lints own (a non-map :default, a
   non-vector :cells, a row of neither kind) are dropped before the check,
   never thrown on."
  [data]
  (let [classes (if (map? (:denial-classes data)) (:denial-classes data) {})
        page-or-control? #(and (map? %) (or (string? (:region %)) (string? (:element %))))
        slots (cond-> {}
                (map? (:default data)) (assoc :default (:default data))
                (map? (:defaults data)) (assoc :defaults (into {} (filter (fn [[k v]] (and (keyword? k) (map? v)))) (:defaults data)))
                (vector? (:cells data)) (assoc :cells (vec (filter page-or-control? (:cells data)))))
        ;; the cells were filtered: map each kept row back to its file index
        cell-index (when (vector? (:cells data))
                     (vec (keep-indexed (fn [i r] (when (page-or-control? r) i)) (:cells data))))]
    (binding [*classes* classes]
      (when (s/explain-data ::class-slots slots)
        (mapv (fn [m] (cond-> m
                        (= :cells (first (:in m))) (update-in [:in 1] #(nth cell-index %))))
              (misfits classes slots))))))
