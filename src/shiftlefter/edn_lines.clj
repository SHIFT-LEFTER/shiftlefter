(ns shiftlefter.edn-lines
  "Line positions for the entries of an EDN file — the def-site index
   (sl-u2r0, judgment call J-a).

   The DATA a glossary or intents file carries is read by `clojure.edn`
   exactly as before; this namespace is a second, guarded pass over the
   same text that answers one question the EDN reader cannot: on which
   line does each entry start? The answer feeds `:def-site` on every
   did-you-mean, so a suggestion names where the suggested thing is
   declared (`Declared in: sl/glossary/subjects.edn:4`).

   ## Why the full reader, and how it is kept honest

   tools.reader's EDN reader attaches no positional metadata to
   collections (verified: only ^meta forms and reader errors carry
   :line). The full Clojure reader (`clojure.tools.reader/read`) does —
   every nested map, vector, list and set of an indexing reader gets
   :line/:column. So the index pass uses the full reader with eval OFF
   and every tagged literal read as data (`tagged-literal`, so any tag the
   EDN reader accepted is accepted here, unevaluated). It is guarded three
   ways: any exception degrades to no lines; a value that does not equal
   the EDN-read value (metadata stripped) degrades to no lines, so the
   index can never disagree with the data; and callers treat a missing
   line as file-only precision. A def-site is never an error.

   Ruled (Chair, 2026-09-16, sl-u2r0 fold-in C1 amended): this mechanism —
   clojure.edn stays the ONE data reader; the index pass uses the full
   reader with eval off and every tag read as data; the structural guard is
   what C1 was for (the index is used only when it agrees with the data);
   a text scan was rejected. Both guard branches and the happy path are
   pinned in svo/glossary_test."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.tools.reader :as reader]
            [clojure.tools.reader.reader-types :as reader-types]))

(defn- strip-meta
  "The value with every collection's metadata removed, for the equality
   guard against the EDN-read value."
  [v]
  (cond
    (map? v) (into {} (map (fn [[k x]] [(strip-meta k) (strip-meta x)])) v)
    (vector? v) (mapv strip-meta v)
    (set? v) (into #{} (map strip-meta) v)
    (seq? v) (map strip-meta v)
    :else v))

(defn index
  "Read `content` (the file's text) with the position-tracking reader and
   return the value with :line/:column metadata on every collection, or
   nil when the pass cannot vouch for itself: a read failure, or a value
   that differs from `edn-value` (the `clojure.edn` read of the same
   text). Pure; never throws."
  [content edn-value]
  (try
    (let [rdr (reader-types/indexing-push-back-reader content)
          v (binding [reader/*read-eval* false
                      reader/*default-data-reader-fn* tagged-literal]
              (reader/read {:eof ::eof} rdr))]
      (when (and (not= ::eof v)
                 (= (strip-meta v) edn-value))
        v))
    (catch Throwable _ nil)))

(defn line-of
  "The start line of the collection at `path` inside an indexed value, or
   nil (no index, path absent, or a scalar — scalars carry no position)."
  [indexed path]
  (some-> (get-in indexed path) meta :line))

(declare key-lines)

(defn entry-lines
  "For the map at `path`: `{key line}` for every entry. An entry whose VALUE
   is a collection gets that collection's own start line. A scalar-valued
   entry (`\"Home\" :any`) carries no position of its own: given the file's
   `content`, it gets the line its KEY starts on (`key-lines`, sl-lmdi);
   without it, or when that pass cannot vouch, the map's line — the
   closest honest position. nil map → {}."
  ([indexed path] (entry-lines nil indexed path))
  ([content indexed path]
   (let [m (get-in indexed path)]
     (if (map? m)
       (let [fallback (:line (meta m))
             by-key (when content (key-lines content indexed path))]
         (into {} (map (fn [[k v]] [k (or (:line (meta v)) (get by-key k) fallback)])) m))
       {}))))

(defn- span-text
  "The text of `content` from (line, column) to (end-line, end-column) as
   the indexing reader reports them: lines 1-based, the start column the
   form's first character (1-based), the end column one past its last."
  [content line column end-line end-column]
  (let [lines (vec (str/split-lines content))
        at (fn [i] (nth lines (dec i) ""))]
    (if (= line end-line)
      (subs (at line) (dec column) (dec end-column))
      (str/join "\n"
                (concat [(subs (at line) (dec column))]
                        (map at (range (inc line) end-line))
                        [(subs (at end-line) 0 (dec end-column))])))))

(defn- skip-blank-indexed!
  "Advance the indexing reader `r` past whitespace, commas and line
   comments, so its line number is where the next form (if any) starts."
  [r]
  (loop []
    (when-let [c (reader-types/peek-char r)]
      (cond
        (or (Character/isWhitespace ^char c) (= \, c)) (do (reader-types/read-char r) (recur))
        (= \; c) (do (loop [] (let [d (reader-types/read-char r)] (when-not (or (nil? d) (= \newline d)) (recur))))
                     (recur))
        :else nil))))

(defn- map-forms
  "The forms inside the map at `path`, in FILE order, each `[form line]`
   with the line it starts on — or nil when the index cannot place the
   map. The map's own start and end position bound its text, and that
   span (braces dropped) is read again form by form with the same reader,
   eval off, every tag as data. Throws on a read failure (callers guard)."
  [content indexed path]
  (let [m (get-in indexed path)
        {:keys [line column end-line end-column]} (meta m)]
    (when (and (map? m) (string? content) line column end-line end-column)
      (let [span (span-text content line column end-line end-column)
            inner (subs span 1 (dec (count span)))
            rdr (reader-types/indexing-push-back-reader inner)]
        (binding [reader/*read-eval* false
                  reader/*default-data-reader-fn* tagged-literal]
          (loop [acc []]
            (skip-blank-indexed! rdr)
            ;; the span starts on the map's own line, so its line 1 is `line`
            (let [at (+ line (dec (reader-types/get-line-number rdr)))
                  f (reader/read {:eof ::eof} rdr)]
              (if (= ::eof f) acc (recur (conj acc [f at]))))))))))

(defn- vouched-keys
  "The map's `[key line]` pairs in FILE order from `map-forms`, or nil when
   the re-read does not yield exactly the map's keys. Never throws."
  [content indexed path]
  (try
    (let [m (get-in indexed path)
          forms (map-forms content indexed path)
          pairs (mapv (fn [[k line]] [(strip-meta k) line]) (take-nth 2 forms))
          ks (map first pairs)]
      (when (and forms
                 (even? (count forms))
                 (= (count ks) (count m))
                 (= (set ks) (set (keys m))))
        pairs))
    (catch Throwable _ nil)))

(defn key-lines
  "sl-lmdi: `{key line}` for the map at `path` — the line each KEY starts
   on, so a scalar-valued entry (`\"Home\" :any`, every `:not-checked`
   reason) can be named at its own line. nil when the index cannot vouch:
   no index, no map there, or a re-read that does not yield exactly the
   map's keys. Pure; never throws."
  [content indexed path]
  (some->> (vouched-keys content indexed path) (into {})))

(defn key-order
  "The keys of the map at `path` in FILE order, or nil when the index
   cannot vouch for it (no index, no map there, or a re-read that does
   not yield exactly the map's keys). Scalar values carry no position, so
   `{\"Home\" :any \"Login\" #{:guest}}` cannot be ordered from `entry-lines`
   alone; `map-forms` re-reads the map's own span instead, so keys come
   back in the order the author wrote them, for any map size. Pure; never
   throws."
  [content indexed path]
  (some->> (vouched-keys content indexed path) (mapv first)))

;; -----------------------------------------------------------------------------
;; One form per file (sl-749r for expectations.edn; sl-9y56 for intent files)
;; -----------------------------------------------------------------------------

(defn- skip-blank!
  "Advance `r` past whitespace, commas and line comments, so its line number
   is where the next form (if any) starts."
  [^clojure.lang.LineNumberingPushbackReader r]
  (loop []
    (let [c (.read r)]
      (cond
        (= -1 c) nil
        (or (Character/isWhitespace (char c)) (= (int \,) c)) (recur)
        (= (int \;) c) (do (loop [] (let [d (.read r)] (when-not (or (= -1 d) (= (int \newline) d)) (recur))))
                           (recur))
        :else (.unread r c)))))

(defn read-one
  "Read `content` as the ONE edn form a data file holds: `{:data d}`,
   `{:data d :trailing-line n}` when a second form starts at line `n` (a
   form the loader would silently drop — comments, whitespace and `#_`
   are skipped by the reader, so only a real form counts), or `{:empty
   true}`. Throws what `edn/read` throws."
  [^String content]
  (with-open [r (clojure.lang.LineNumberingPushbackReader.
                 (io/reader (.getBytes content "UTF-8")))]
    (let [data (edn/read {:eof ::eof} r)]
      (if (= ::eof data)
        {:empty true}
        (do (skip-blank! r)
            (let [line (.getLineNumber r)]
              (cond-> {:data data}
                (not= ::eof (edn/read {:eof ::eof} r)) (assoc :trailing-line line))))))))
