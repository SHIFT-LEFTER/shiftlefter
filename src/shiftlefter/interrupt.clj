(ns shiftlefter.interrupt
  "One test for \"this throw is an interrupt\" (sl-900i). A thread's
   interrupt is a request to STOP, never an ordinary failure: a broad catch
   that turns it into a failed look, a failed step or a driver error
   clears the thread's flag and lets the run go on as if nothing asked it
   to stop. Every such catch on a run's path asks `interrupt?` first and,
   on yes, hands the throw on with the flag restored
   (`rethrow-if-interrupt!`) or stops the way its caller stops (the step
   loop's step-boundary stop).

   An interrupt arrives bare (`InterruptedException`) or wrapped: an NIO
   channel closed by the interrupt (`ClosedByInterruptException`), blocking
   I/O cut short (`InterruptedIOException`, but not its subclass
   `SocketTimeoutException`, which is a timeout), any of them inside an ex-info a
   driver or client library raised. So the whole cause chain is read.

   A leaf: it requires nothing of ShiftLefter's, so the browser boundary,
   the denials matrix and the step engine can all use it."
  (:import (java.io InterruptedIOException)
           (java.net SocketTimeoutException)
           (java.nio.channels ClosedByInterruptException)))

(defn- interrupt-class?
  "An interrupt's own classes. `SocketTimeoutException` extends
   `InterruptedIOException` but is a timeout, not an interrupt: excluded."
  [t]
  (or (instance? InterruptedException t)
      (instance? ClosedByInterruptException t)
      (and (instance? InterruptedIOException t)
           (not (instance? SocketTimeoutException t)))))

(defn interrupt?
  "True when `t`, or any throwable in its cause chain, is an interrupt.
   A chain that loops is read once round."
  [t]
  (loop [t t seen #{}]
    (cond
      (nil? t) false
      (contains? seen t) false
      (interrupt-class? t) true
      :else (recur (.getCause ^Throwable t) (conj seen t)))))

(defn restore-flag!
  "Set the current thread's interrupt flag again (a catch cleared it)."
  []
  (.interrupt (Thread/currentThread)))

(defn rethrow-if-interrupt!
  "When `t` is an interrupt: restore the flag and rethrow `t` as it is.
   Otherwise return nil, so the caller's own handling runs."
  [t]
  (when (interrupt? t)
    (restore-flag!)
    (throw t)))
