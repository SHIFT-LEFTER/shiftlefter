(ns shiftlefter.test-helpers.fake-clock
  "A scripted clock for the derived-denials tests (sl-dej4): time is an
   atom that advances only when something sleeps, so a poll loop runs at
   full speed and every `-ms` it records is exact and the same on a
   starved machine. The shape is `settle`'s and the executor's: `:now`
   (fn → ms) and `:sleep` (fn [ms]).")

(defn clock
  "`{:now :sleep :at}` — `:at` reads the time without advancing it. `:sleep`
   behaves like `Thread/sleep` on an interrupted thread: it clears the flag
   and throws `InterruptedException`, so the executor's interrupt path (R3
   on sl-beaw) is exercised exactly as on the JVM clock."
  []
  (let [t (atom 0)]
    {:now (fn [] @t)
     :sleep (fn [ms]
              (when (Thread/interrupted)
                (throw (InterruptedException. "sleep interrupted")))
              (swap! t + (long ms)))
     :at (fn [] @t)}))
