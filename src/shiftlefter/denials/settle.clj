(ns shiftlefter.denials.settle
  "WHEN a derived-denials visit is named (sl-5ns1; stage 2 sitting ruling
   S12, option b with the three-bin definition and the corrected point 3).

   The browser has opened a page's address. Every look sorts what it shows
   into one of three bins — LET IN (the address matches and the page's
   landmark is visible), REFUSED OF A DECLARED KIND (a refusal signature
   matched), or NEITHER — and the engine keeps looking until a deadline.
   Only the first two are ANSWERS. A visit is NAMED when the same answer
   has been seen at two looks at least one settle time apart with no
   DIFFERENT answer between them; a different answer replaces the candidate
   and its clock restarts; a `neither` look is \"no answer yet\" — it never
   settles and never resets (a mid-paint blank does not restart the clock;
   plan call C2). At the deadline with nothing named the visit is
   `:unclassified`, in one of two shapes: no answer was ever seen
   (\"matched nothing declared; the browser was at /x, no declared landmark
   visible\") or answers came and went (\"never settled: Editor at 0.2 s,
   :denied/redirect at 0.9 s\"). The last look lands at the deadline edge.

   Every named visit also records when its answer was FIRST seen and when
   it settled — the measurement the first slice reports (what the settle
   default should be).

   Pure over an injected clock: `poll-visit` takes `:now` and `:sleep` so
   the rule is unit-tested without a browser; the executor passes the real
   ones. An answer is any non-nil value compared with `=` — the executor
   uses `:let-in` and the refusal class keyword; nil is `neither`."
  (:require [clojure.string :as str]))

(defn monotonic-ms
  "Milliseconds on the JVM's monotonic clock (`System/nanoTime`), the
   matrix's default `:now` (sl-4dih, as sl-p4cl did for the step poll
   kernel). Only differences mean anything; a wall-clock step (NTP, a
   sleep/wake, a hand-set clock) cannot move it, so a visit is never named
   on looks a few ms apart nor a window held open by a backward step."
  []
  (quot (System/nanoTime) 1000000))

(defn- elapsed-fn
  "A fn of no args giving the ms elapsed on `now` since this was made, as
   the sum of the clock's FORWARD steps between reads (sl-4dih F1): it
   never decreases, and a clock that steps backward (injected, or odd)
   costs at most the one read it lands in — the time already kept is
   neither rewound nor paid again. On a steady clock it is exactly
   `(- (now) start)`."
  [now]
  (let [prev (volatile! (now))
        acc (volatile! 0)]
    (fn []
      (let [n (now)
            d (- n @prev)]
        (vreset! prev n)
        (vswap! acc + (max 0 d))))))

(defn- change-points
  "The definite looks where the answer changed from the previous definite
   look — what the never-settled line lists ([t answer] pairs)."
  [looks]
  (->> looks
       (filter (comp some? :answer))
       (reduce (fn [acc {:keys [at answer]}]
                 (if (= answer (:answer (peek acc)))
                   acc
                   (conj acc {:at at :answer answer})))
               [])))

(defn both-answer?
  "sl-i5a2: is `answer` a look's `{:landmark-and-refusal class}` — the
   page's own landmark and an in-page refusal, both showing?"
  [answer]
  (and (map? answer) (contains? answer :landmark-and-refusal)))

(defn- landmark-look?
  "Did a look with this answer show the page's own landmark?"
  [answer]
  (or (= :let-in answer) (both-answer? answer)))

(defn- sighting
  "sl-3z0k (the Chair, 11-20 19:32; Tower's wording, 19:41): a visit NAMED
   as a refusal whose page was LET IN at an earlier look — a protected page
   shown to a refused type before it moved — records what was seen, and no
   more: the first look that showed the page's landmark, and the refusal's
   first sighting (the settled answer's `:first-seen-ms`). It never claims
   how long the page was shown (it may have gone any time between the two
   looks), it is never a failure, and the verdict is unchanged. nil — no
   claim at all — when no let-in look came before the refusal, or the visit
   was named as let in.

   sl-i5a2 (C2, recording only): a look that showed the landmark AND a
   refusal (`{:landmark-and-refusal c}`) showed the landmark too, so it
   counts here as a let-in look does; the settled verdict is unchanged."
  [looks answer since]
  (when-not (= :let-in answer)
    (when-let [{:keys [at]} (first (filter #(and (landmark-look? (:answer %)) (< (:at %) since))
                                           looks))]
      {:landmark-seen-at at :refusal-first-seen-at since})))

(defn- seconds [ms] (format "%.1f s" (/ ms 1000.0)))

(defn label
  "How an answer reads in a report line: `:let-in` as the page's own name,
   a refusal as its class keyword, both showing (sl-i5a2) as `Admin with
   :denied/forbidden`."
  [answer page]
  (cond
    (= :let-in answer) page
    (both-answer? answer) (str page " with " (pr-str (:landmark-and-refusal answer)))
    :else (pr-str answer)))

(defn unclassified-text
  "The two report shapes of an unclassified visit (S12 point 5, corrected):
   `matched nothing declared; the browser was at /x, no declared landmark
   visible` when no answer was ever seen; else `never settled: Editor at
   0.2 s, :denied/redirect at 0.9 s, …`."
  [{:keys [reason url seen text]} page]
  (case reason
    ;; sl-jmks: a landmark or control that matched two elements
    :ambiguous-element (str "ambiguous: " text)
    ;; sl-b2fz: a look that failed — never read as absent
    :observation-failed (str "look failed: " text)
    ;; sl-t7l1: the page was gone at the control group's last look
    :page-lost (str "page lost: " text)
    ;; sl-i5a2: the page's landmark and an in-page refusal, both showing
    :landmark-and-refusal (str "landmark and refusal: " text
                               (when url (str " (the browser was at " url ")")))
    :nothing-declared
    (str "matched nothing declared; the browser was at " (or url "<no address>")
         ", no declared landmark visible")
    (str "never settled: "
         (str/join ", " (map (fn [{:keys [at answer]}]
                               (str (label answer page) " at " (seconds at)))
                             seen)))))

(defn poll-visit
  "Look repeatedly until an answer settles or the deadline passes.

   `look-fn` is `(fn [] {:answer a-or-nil :url s …})` — one look at the
   browser. `opts`: `:settle-ms`, `:deadline-ms`, `:interval-ms`, and the
   clock — `:now` (fn → ms) and `:sleep` (fn [ms]); the defaults are the
   JVM's monotonic clock (`monotonic-ms`, sl-4dih) and `Thread/sleep`.
   Elapsed time never decreases, whatever `:now` does.

   Returns `{:outcome :named :answer a :first-seen-ms t0 :settled-ms t1
   :looks n :last-url s}` — plus `:flash {:landmark-seen-at t
   :refusal-first-seen-at t0}` when a refusal's page was let in first
   (sl-3z0k) — or `{:outcome :unclassified :unclassified
   {:reason :nothing-declared :url s} | {:reason :never-settled :seen
   [{:at :answer} …]} :looks n :last-url s :elapsed-ms t}`."
  [look-fn {:keys [settle-ms deadline-ms interval-ms now sleep]
            :or {now monotonic-ms
                 sleep #(Thread/sleep (long %))}}]
  (let [elapsed (elapsed-fn now)]
    (loop [looks [] candidate nil since nil]
      (let [t (elapsed)
            {:keys [answer url] :as look} (look-fn)
            looks (conj looks (assoc look :at t))
            same? (and (some? answer) (= answer candidate))
            [candidate since] (cond
                                (nil? answer) [candidate since]
                                same? [candidate since]
                                :else [answer t])]
        (cond
          (and same? (>= (- t since) settle-ms))
          (let [flash (sighting looks answer since)]
            (cond-> {:outcome :named :answer answer :first-seen-ms since :settled-ms t
                     :looks (count looks) :first-url (:url (first looks)) :last-url url}
              flash (assoc :flash flash)))

          (>= t deadline-ms)
          (let [seen (change-points looks)]
            {:outcome :unclassified
             :unclassified (if (empty? seen)
                             {:reason :nothing-declared :url url}
                             {:reason :never-settled :seen seen})
             :looks (count looks) :first-url (:url (first looks)) :last-url url :elapsed-ms t})

          :else
          (do (sleep (min interval-ms (- deadline-ms t)))
              (recur looks candidate since)))))))

(defn poll-group
  "The second half of a page's control checks, ALL AT ONCE (sl-fdv7, the
   joint poll; Tower's GO 11-20): the owning page has already settled as
   recognized; every control is looked for in each poll cycle, on ONE
   clock that starts now (the page settle), each through its own window —
   by default one settle time (a refusal control); a SHOWN check passes the
   verification deadline (sl-ilq3: the app may render its control late).
   Looked for one after another, a control's first look came after its
   siblings' whole windows, so a sighting's time measured the looking
   order, not the app.

   `checks` is `[{:state-fn f :window-ms w} …]`; each `f` is
   `(fn [] :present | :disabled | nil)` — visible and enabled, visible and
   not enabled (S16), not there (a boolean reads as present / nil) — or
   `{:error x}` (the look failed; that check ends with it). The rule per
   check (Tower's pin P3 on sl-tf6n): an ENABLED look wins at once — a
   positive fact settles like a refusal — else the LAST look's state once a
   look lands AT OR AFTER the window (never earlier, however long a cycle
   ran): `:disabled` (rendered, never enabled) or `:absent`. A check that
   has its answer drops out of later cycles.

   Returns one result per check, in order: `{:answer :present|:disabled|:absent
   :visible-after-ms t|nil :window-ms w :looked-for-ms t :looks n :cycle-ms c}`
   — every time in ms from the start (the page settle); for `:present` the
   time it was first seen enabled, for `:disabled` the time it was first
   seen rendered, nil for `:absent`; `:looked-for-ms` the time of the
   check's last look; `:cycle-ms` the LONGEST cycle the group took (Tower's
   condition 3: a coarse clock is visible) — or `{:error x :looks n
   :looked-for-ms t :cycle-ms c}`."
  [checks {:keys [settle-ms interval-ms now sleep]
           :or {now monotonic-ms
                sleep #(Thread/sleep (long %))}}]
  (let [elapsed (elapsed-fn now)
        n (count checks)
        window-of (fn [i] (or (:window-ms (nth checks i)) settle-ms))]
    (loop [pending (vec (range n))
           state (vec (repeat n {:looks 0 :rendered-at nil}))
           done (vec (repeat n nil))
           worst 0]
      (if (empty? pending)
        (mapv #(assoc % :cycle-ms worst) done)
        (let [cycle-start (elapsed)
              [state done still]
              (reduce
               (fn [[state done still] i]
                 (let [t (elapsed)
                       raw ((:state-fn (nth checks i)))
                       looks (inc (get-in state [i :looks]))
                       window (window-of i)]
                   (if (and (map? raw) (contains? raw :error))
                     [state (assoc done i {:error (:error raw) :looks looks :looked-for-ms t}) still]
                     (let [s (cond (true? raw) :present (keyword? raw) raw :else nil)
                           rendered-at (or (get-in state [i :rendered-at]) (when s t))
                           state (assoc state i {:looks looks :rendered-at rendered-at})]
                       (cond
                         (= :present s)
                         [state (assoc done i {:answer :present :visible-after-ms t :window-ms window
                                               :looked-for-ms t :looks looks}) still]
                         (>= t window)
                         [state (assoc done i (if (= :disabled s)
                                                {:answer :disabled :visible-after-ms rendered-at :window-ms window
                                                 :looked-for-ms t :looks looks}
                                                {:answer :absent :visible-after-ms nil :window-ms window
                                                 :looked-for-ms t :looks looks}))
                          still]
                         :else [state done (conj still i)])))))
               [state done []]
               pending)
              t-end (elapsed)
              worst (max worst (- t-end cycle-start))]
          (when (seq still)
            ;; the next cycle at the interval, or sooner when a window ends
            (sleep (max 0 (min interval-ms (apply min (map #(- (window-of %) t-end) still))))))
          (recur still state done worst))))))

(defn poll-presence
  "The second half of a control check (S12 point 6, sl-k22l's
   second-refusal rule, plan call C11): the owning page has already settled
   as recognized; now the element is looked for through a WINDOW —
   `:window-ms`, by default one settle time (a refusal control); a SHOWN
   check passes the verification deadline (sl-ilq3: the app may render its
   control late).

   `state-fn` is `(fn [] :present | :disabled | nil)` — visible and
   enabled, visible and not enabled (S16), not there (a boolean reads as
   present / nil). The rule (Tower's pin P3 on sl-tf6n): an ENABLED look
   wins at once — a positive fact settles like a refusal — else the LAST
   look's state at the window's end: `:disabled` (rendered, never enabled)
   or `:absent`. So a control disabled while a form loads and enabled a
   moment later is `:present`; one that is rendered and then taken away is
   `:absent`; one that appears late, disabled, is `:disabled`.

   Returns `{:answer :present|:disabled|:absent :visible-after-ms t|nil
   :window-ms w :looks n}` — for `:present` the time it was first seen
   enabled, for `:disabled` the time it was first seen rendered, nil for
   `:absent`; the window is what corroboration compares the time with (pin
   P4 on sl-ilq3)."
  [state-fn {:keys [settle-ms window-ms] :as opts}]
  ;; sl-fdv7: one control is a group of one — the same rule, one place
  (-> (first (poll-group [{:state-fn state-fn :window-ms (or window-ms settle-ms)}] opts))
      (dissoc :cycle-ms :looked-for-ms)))
