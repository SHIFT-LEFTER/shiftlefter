(ns shiftlefter.spec-keys
  "Closed keys, read off the spec (sl-ev84, sl-jigp, sl-9y56; Chair 11-24).

   `s/keys` is open: a map with a key the spec does not name conforms, so a
   misspelt key loads clean and the setting it meant is silently not
   applied. This namespace reads the allowed key set from each `s/keys`
   spec's own form (the sl-0jjj approach) and lists the keys a value has
   that its spec does not name — at every level the spec describes.

   It FINDS problems and names nothing: every caller turns a problem into
   its own named error at its own site (a config error, an expectations
   issue with its line, an intent load error with its def-site). Small and
   spec-shaped on purpose; the project moves to Malli after 0.5.9
   (sl-hwfq).

   What the walk reads:
   - `s/keys` (`:req`, `:opt`, `:req-un`, `:opt-un`; an `(or …)`/`(and …)`
     in `:req` counts every key it names), seen through `s/nilable`,
     `s/and` (its first spec), `s/nonconforming`, `s/merge` (the union) and
     a spec name that aliases another;
   - into each known key whose spec is one of those;
   - into each value of an `s/map-of`, and each element of an `s/coll-of` /
     `s/every`, whose element spec is one;
   - an `s/or` whose branches are `s/keys`: the known set is their union
     (which branch a value is, is the caller's check).
   `:open` (a set of spec names) stops the walk at a spec another check
   owns."
  (:require [clojure.spec.alpha :as s]
            [clojure.string :as str]
            [shiftlefter.text :as text]))

(defn- form-of
  "The form of `x`: a registered spec name's form, a spec object's form, or
   `x` itself when it is already a form."
  [x]
  (cond
    (keyword? x) (when (s/get-spec x) (s/form x))
    (s/spec? x) (s/form x)
    (s/regex? x) (s/form x)
    :else x))

(defn- op [f] (when (seq? f) (first f)))

(defn- key-names
  "Every keyword a `:req`/`:opt` vector names, an `(or …)`/`(and …)` group
   included."
  [v]
  (filter keyword? (tree-seq coll? seq v)))

(defn- keys-form
  "The `s/keys` form `spec` describes, through the wrappers, or nil.
   `s/merge` answers a synthetic `s/keys` form with the union."
  [spec]
  (loop [f (form-of spec) depth 0]
    (when (< depth 16)
      (cond
        (keyword? f) (recur (form-of f) (inc depth))
        (= `s/keys (op f)) f
        (#{`s/nilable `s/and `s/nonconforming} (op f)) (recur (form-of (second f)) (inc depth))
        (= `s/merge (op f))
        (let [parts (keep keys-form (rest f))]
          (when (seq parts)
            (cons `s/keys (mapcat rest parts))))
        :else nil))))

(defn keys-of
  "`{key qualified-spec}` for the `s/keys` spec `spec` describes: the
   unqualified name for `:req-un`/`:opt-un`, the qualified keyword itself
   for `:req`/`:opt`. nil when `spec` is not an `s/keys` spec."
  [spec]
  (when-let [f (keys-form spec)]
    (reduce (fn [acc [kind v]]
              (into acc (map (fn [q] [(if (#{:req-un :opt-un} kind) (keyword (name q)) q) q]))
                    (key-names v)))
            {}
            (partition 2 (rest f)))))

(defn- shape
  "What the walk does with `spec`: `{:keys {k spec}}`, `{:vals spec}` (an
   `s/map-of`), `{:elements spec}` (an `s/coll-of`/`s/every`), or nil."
  [spec]
  (if-let [ks (keys-of spec)]
    {:keys ks}
    (loop [f (form-of spec) depth 0]
      (when (< depth 16)
        (cond
          (keyword? f) (recur (form-of f) (inc depth))
          (#{`s/nilable `s/and `s/nonconforming} (op f)) (recur (form-of (second f)) (inc depth))
          (#{`s/map-of `s/every-kv} (op f)) {:vals (nth f 2)}
          (#{`s/coll-of `s/every} (op f)) {:elements (second f)}
          (= `s/or (op f))
          (let [branches (keep keys-of (take-nth 2 (drop 2 f)))]
            (when (seq branches) {:keys (apply merge branches)}))
          :else nil)))))

(defn- suggestion
  "The likeliest known key for `k`: a near spelling (`:max-paralel` →
   `:max-parallel`), else the one known key `k` starts (`:junit` →
   `:junit-xml`)."
  [k known]
  (when (keyword? k)
    (or (text/suggest-similar k (vec (sort known)) 2)
        (let [starts (filter #(and (keyword? %) (str/starts-with? (name %) (name k))) known)]
          (when (= 1 (count starts)) (first starts))))))

(defn unknown-keys
  "Every key in `value` that the spec describing it does not name, at
   every level the spec describes: `[{:path [..] :key k :known #{..}
   :suggestion s-or-nil} …]` in walk order, `:path` the map holding the
   key (map keys and vector indexes, as `get-in` reads them). A value of
   the wrong shape is not walked — shape is the spec's own check.
   `opts`: `:open` — spec names the walk does not enter."
  ([spec value] (unknown-keys spec value nil))
  ([spec value {:keys [open] :or {open #{}}}]
   (letfn [(walk [spec v path]
             (when-not (and (keyword? spec) (contains? open spec))
               (let [{ks :keys vals :vals elements :elements} (shape spec)]
                 (cond
                   (and ks (map? v))
                   (concat
                    (for [k (sort-by pr-str (keys v))
                          :when (not (contains? ks k))
                          :let [known (set (keys ks))]]
                      {:path path :key k :known known
                       :suggestion (suggestion k known)})
                    (mapcat (fn [[k child]]
                              (when (contains? v k) (walk child (get v k) (conj path k))))
                            (sort-by (comp pr-str key) ks)))

                   (and vals (map? v))
                   (mapcat (fn [[k x]] (walk vals x (conj path k)))
                           (sort-by (comp pr-str key) v))

                   (and elements (sequential? v))
                   (mapcat (fn [i x] (walk elements x (conj path i)))
                           (range) v)

                   :else nil))))]
     (vec (walk spec value [])))))

(defn known-list
  "The known keys of a problem, space-separated in sort order — the one
   spelling every caller's message uses."
  [known]
  (apply str (interpose " " (map pr-str (sort-by pr-str known)))))

(defn describe
  "The sentence every caller's message uses: `<where> has unknown key :k —
   <where> takes :a :b; did you mean :c?`. `where` is how the caller names
   the map (`[:runner :report]`, `expectations.edn [:cells 2]`)."
  [where {:keys [key known suggestion]}]
  (str where " has unknown key " (pr-str key) " — " where " takes " (known-list known)
       (when suggestion (str "; did you mean " (pr-str suggestion) "?"))))

;; -----------------------------------------------------------------------------
;; Values — what a leaf spec takes, in words
;; -----------------------------------------------------------------------------

(def ^:private pred-words
  {`boolean? "true or false"
   `true? "true"
   `false? "false"
   `pos-int? "a positive integer"
   `nat-int? "a non-negative integer"
   `int? "an integer"
   `number? "a number"
   `string? "a string"
   `keyword? "a keyword"
   `qualified-keyword? "a namespaced keyword"
   `map? "a map"
   `nil? "nil"
   `vector? "a vector"
   `sequential? "a list or vector"})

(defn expected
  "What `spec` (a name, spec or form) takes, in words: `true or false`,
   `a positive integer`, `one of :a :b`, `a string or nil`. Falls back to
   the spec's abbreviated form."
  [spec]
  (let [f (form-of spec)]
    (cond
      (and (keyword? f) (not= f spec)) (expected f)
      (contains? pred-words f) (get pred-words f)
      (set? f) (str "one of " (known-list f))
      (= `s/nilable (op f)) (str (expected (second f)) " or nil")
      (= `s/or (op f)) (apply str (interpose " or " (map expected (take-nth 2 (drop 2 f)))))
      (#{`s/and `s/with-gen} (op f)) (expected (second f))
      (#{`s/coll-of `s/every} (op f)) (str "a collection of " (expected (second f)))
      (= `s/keys (op f)) "a map"
      :else (pr-str (s/abbrev f)))))

(defn- missing-key?
  "An `s/keys` problem for a required key that is absent — the shape of
   the map, not a value; callers check their own required keys."
  [{:keys [pred]}]
  (and (seq? pred) (= `fn (first pred))
       (let [body (last pred)]
         (and (seq? body) (= `contains? (first body))))))

(defn- entry-free-in
  "explain-data's `:in` with an `s/map-of`'s map-entry index dropped —
   `[:capture :screenshot 1]` reads as `[:capture :screenshot]`, the path
   `get-in` reads (index 0, a bad KEY, names the key the same way)."
  [value in]
  (loop [v value in (seq in) out []]
    (if-not in
      out
      (let [[k & more] in]
        (if (and (map? v) (contains? v k) (#{0 1} (first more))
                 (not (sequential? (get v k))))
          (recur (when (= 1 (first more)) (get v k)) (next more) (conj out k))
          (recur (when (or (map? v) (sequential? v)) (get v k)) more (conj out k)))))))

(defn value-problems
  "Every place `value` fails `spec`, one per path: `[{:in [..] :val v
   :expected \"…\"} …]`, read off `s/explain-data` — `:in` the path inside
   `value`, `:expected` the words for the spec AT that path (all of an
   `s/or`'s branches, not the one that failed last). A required key that
   is absent is not a value problem and is left out. Empty when `value`
   conforms."
  [spec value]
  (let [problems (remove missing-key? (::s/problems (s/explain-data spec value)))]
    (->> problems
         (map #(update % :in (fn [in] (entry-free-in value in))))
         (group-by :in)
         (sort-by (comp pr-str key))
         (mapv (fn [[in ps]]
                 (let [leaf (last (:via (first ps)))]
                   {:in in
                    :val (:val (first ps))
                    :expected (if (and leaf (not= leaf spec))
                                (expected leaf)
                                (expected (:pred (first ps))))}))))))
