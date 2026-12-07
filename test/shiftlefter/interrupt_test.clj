(ns shiftlefter.interrupt-test
  "sl-900i: the one interrupt test every broad catch on a run's path asks."
  (:require [clojure.test :refer [deftest is testing]]
            [shiftlefter.interrupt :as interrupt])
  (:import (java.io InterruptedIOException)
           (java.nio.channels ClosedByInterruptException)))

(deftest an-interrupt-is-found-anywhere-in-the-cause-chain
  (testing "bare"
    (is (interrupt/interrupt? (InterruptedException.)))
    (is (interrupt/interrupt? (ClosedByInterruptException.)))
    (is (interrupt/interrupt? (InterruptedIOException.))))
  (testing "wrapped, at any depth"
    (is (interrupt/interrupt? (ex-info "driver call" {} (ClosedByInterruptException.))))
    (is (interrupt/interrupt? (RuntimeException. "a" (ex-info "b" {} (InterruptedException.))))))
  (testing "anything else is not"
    (is (not (interrupt/interrupt? (ex-info "no such element" {:type :browser/no-such-element}))))
    (is (not (interrupt/interrupt? (java.net.SocketTimeoutException.)))
        "a socket timeout extends InterruptedIOException but is a timeout")
    (is (not (interrupt/interrupt? (ex-info "read timed out" {} (java.net.SocketTimeoutException.)))))
    (is (not (interrupt/interrupt? nil))))
  (testing "a cause chain that loops is read once round"
    (let [a (Exception. "a") b (Exception. "b" a)]
      (.initCause a b)
      (is (not (interrupt/interrupt? b))))))

(deftest rethrow-restores-the-flag-and-hands-on-the-original
  (let [t (ex-info "driver call" {} (ClosedByInterruptException.))
        out (try (interrupt/rethrow-if-interrupt! t) :returned (catch Exception e e))
        flag (Thread/interrupted)]
    (is (identical? t out))
    (is flag "the flag was set (read, and so cleared, at once)"))
  (is (nil? (interrupt/rethrow-if-interrupt! (ex-info "x" {}))) "not an interrupt: nil, the caller handles it")
  (is (not (Thread/interrupted))))
