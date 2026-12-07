(ns shiftlefter.test-helpers.temp-paths-test
  "sl-arym: the run's temp-path cleanup deletes what it recorded, and
   nothing else — it never follows a symlink out of a recorded directory,
   and it skips a recorded path that is gone, is a symlink, or is no longer
   the kind of thing that was made."
  (:require [babashka.fs :as fs]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.test-helpers :as th]))

(deftest the-cleanup-deletes-what-was-recorded-and-nothing-outside-it
  (let [outside (fs/create-temp-dir {:prefix "sl-arym-outside"})
        keep-me (fs/path outside "keep.txt")
        _ (spit (str keep-me) "must survive")
        recorded (fs/create-temp-dir {:prefix "sl-arym-recorded"})
        _ (spit (str (fs/path recorded "inner.txt")) "x")
        _ (fs/create-sym-link (fs/path recorded "link-out") outside)
        a-file (fs/create-temp-file {:prefix "sl-arym-file"})
        gone (fs/path recorded "never-made")
        now-a-file (fs/create-temp-file {:prefix "sl-arym-was-a-dir"})
        link-itself (fs/path (str outside "-link"))
        _ (fs/create-sym-link link-itself outside)
        r (th/delete-temp-paths [[:dir recorded] [:file a-file] [:dir gone]
                                 [:dir now-a-file] [:dir link-itself]])]
    (testing "the recorded directory and file are gone"
      (is (not (fs/exists? recorded)))
      (is (not (fs/exists? a-file))))
    (testing "the symlink inside the recorded directory was removed, its target untouched"
      (is (fs/exists? keep-me))
      (is (= "must survive" (slurp (str keep-me)))))
    (testing "a gone path, a recorded dir that is now a file, and a recorded symlink are skipped"
      (is (fs/exists? now-a-file))
      (is (fs/exists? outside) "the symlink's target is never deleted")
      (is (= {:deleted 2 :skipped 3} r)))
    (fs/delete-if-exists link-itself)
    (fs/delete-if-exists now-a-file)
    (fs/delete-tree outside)))
