(ns shiftlefter.runner.cause-chain
  "The cause chain of a throwable as data, and THE load-error every
   user-Clojure-file loader builds from it (setup.clj's since sl-csqs,
   hooks.clj's since sl-b6eb, step files' since sl-35tc). Its own
   home so the hooks loader does not have to depend on the setup lifecycle
   — and pull adapters.registry and discover into its load path — for a
   helper that knows nothing about either (tower-shepherd, b6eb fisk P1).")

(defn cause-chain
  "The throwable and its causes, outermost first, as
   `[{:class :message (:line :column :source)} …]` (sl-csqs). A Clojure
   compiler or reader error wraps the real complaint — an unresolved
   symbol, an EOF while reading — one or two causes down; the location
   keys come from the compiler's own ex-data when it carries them. Capped
   at ten links so a cyclic cause graph cannot loop."
  [^Throwable t]
  (->> (iterate (fn [^Throwable c] (.getCause c)) t)
       (take-while some?)
       (take 10)
       (mapv (fn [^Throwable c]
               (let [{:clojure.error/keys [source line column]} (ex-data c)]
                 (cond-> {:class (.getName (class c)) :message (ex-message c)}
                   source (assoc :source source)
                   line   (assoc :line line)
                   column (assoc :column column)))))))

(defn load-error
  "THE error a loader of a user Clojure file builds when loading `path`
   threw `t` (sl-35tc: one builder for setup.clj, hooks.clj and step files —
   three copies drifted, and the step loader's dropped the cause). The
   cause chain rides the message, one line per cause, so every surface that
   prints :message (the stderr line, the EDN planning block) shows the
   compiler's actual complaint — `Unable to resolve symbol`, an EOF — not
   just its `Syntax error compiling at …` wrapper.
   `{:type type :message \"Failed to load <what>: …\" :path path
     :cause <outer class name> :causes [chain]}`."
  [type what path ^Throwable t]
  (let [chain (cause-chain t)]
    {:type    type
     :message (str "Failed to load " what ": " (ex-message t)
                   (apply str (for [c (rest chain)]
                                (str "\n  caused by: " (:class c) ": " (:message c)))))
     :path    path
     :cause   (.getName (class t))
     :causes  chain}))
