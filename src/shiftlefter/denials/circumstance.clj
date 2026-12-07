(ns shiftlefter.denials.circumstance
  "The circumstance a derived-denials plan is made under (sl-lqhv, R9; the
   July design's E4): a flat map of declared feature-flag / cohort pins the
   project writes in its config as top-level `:circumstance {…}`. Without it
   a cell that flips because someone toggled an experiment is
   indistinguishable from an authorization regression, so the plan carries
   the map AND a stable id of it; stage 2 (sl-nmrc) refuses to run cells
   against an undeclared flag surface.

   Rules (R9): keys are keywords or strings, unique and case-sensitive;
   values are scalars — string, number, boolean (false allowed), keyword;
   nil, a collection, or any other value is an error NAMING THE KEY. The
   id is a hash over the canonical form (pairs sorted by key), so two
   configs that spell the same pins in a different order share an id.
   Duplicate keys never reach here: the EDN reader throws on them at
   config load, and that error already names the key.

   Pure. `canonicalize` is the one entry point."
  (:import [java.security MessageDigest]))

(defn- scalar? [v]
  (or (string? v) (number? v) (boolean? v) (keyword? v)))

(defn- key-ok? [k]
  (or (keyword? k) (string? k)))

(defn- sha256-hex [^String s]
  (let [digest (.digest (MessageDigest/getInstance "SHA-256") (.getBytes s "UTF-8"))]
    (apply str (map #(format "%02x" (bit-and % 0xff)) digest))))

(def id-length
  "Hex characters kept of the SHA-256 — enough to tell circumstances apart
   in a plan header, short enough to read aloud."
  12)

(defn canonicalize
  "Canonicalize a declared circumstance map.

   Returns:
   - {:ok nil}                                  — nothing declared (nil)
   - {:ok {:map <sorted pairs as a map> :pairs [[k v] …] :id \"<hex>\"}}
   - {:error {:type :circumstance/not-a-map | :circumstance/invalid-key |
              :circumstance/invalid-value :key k :message …}}

   The error names the first offending key in canonical (sorted) order so
   the same bad map always reports the same key."
  [m]
  (cond
    (nil? m)
    {:ok nil}

    (not (map? m))
    {:error {:type :circumstance/not-a-map
             :message (str ":circumstance must be a flat map of declared pins, got "
                           (pr-str m))}}

    :else
    ;; sl-ibim: ordered by the key's PRINTED form, which keeps its type
    ;; (`:mode` and `":mode"` are distinct keys and never tie), and the
    ;; offending ENTRY is found — `some` on a key would lose a nil or false
    ;; key, letting it through as a valid circumstance
    (let [pairs (vec (sort-by (comp pr-str key) m))
          bad-key (some (fn [[k _]] (when-not (key-ok? k) [k])) pairs)
          bad-val (some (fn [[k v]] (when-not (scalar? v) [k])) pairs)]
      (cond
        (some? bad-key)
        (let [[k] bad-key]
          {:error {:type :circumstance/invalid-key
                   :key k
                   :message (str ":circumstance key " (pr-str k)
                                 " must be a keyword or a string")}})

        (some? bad-val)
        (let [[bad-val] bad-val
              v (get m bad-val)]
          {:error {:type :circumstance/invalid-value
                   :key bad-val
                   :message (str ":circumstance key " (pr-str bad-val)
                                 " has value " (pr-str v)
                                 " — a pin is a string, number, boolean or keyword"
                                 (when (nil? v) " (nil is not a declared value: drop the key or set it)")
                                 (when (coll? v) " (collections are not flat pins)"))}})

        :else
        {:ok {:map (into (array-map) pairs)
              :pairs pairs
              :id (subs (sha256-hex (pr-str pairs)) 0 id-length)}}))))

(defn describe
  "One line for the plan header: `none declared`, or the canonical map and
   its id."
  [canonical]
  (if (nil? canonical)
    "none declared"
    (str (pr-str (:map canonical)) " id " (:id canonical))))
