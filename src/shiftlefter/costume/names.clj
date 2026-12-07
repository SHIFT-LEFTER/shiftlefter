(ns shiftlefter.costume.names
  "The one rule for a costume name (sl-a8j1). A costume IS the folder
   (wardrobe)/(name), so its name is a path segment: an empty name was the
   wardrobe itself and `..` its parent, and `sl costume destroy \"\" --force`
   deleted every costume. Every place a costume is named holds it to this
   rule: the `sl costume` verbs and `--take-costume`, the costume API, the
   wardrobe's paths, a glossary `:wears` and a `:costumes` config key.

   A leaf on purpose: pure, no requires, so config and the glossary (near
   the bottom of the stack) can use it without pulling in the wardrobe.")

(def costume-name-re
  "A costume name: letters, digits, `.`, `_` and `-`, starting with a letter
   or a digit — so never empty, never `.` or `..`, never a path."
  #"[A-Za-z0-9][A-Za-z0-9_.-]*")

(def costume-name-rule
  "The rule in words, for every refusal that names it."
  "letters, digits, . _ and -, starting with a letter or a digit")

(defn valid-costume-name?
  "True when `n` (a string, or a keyword with no namespace) is a costume
   name. A keyword is checked whole: `(keyword \"a/b\")` reads as namespace
   `a`, name `b`, and is not a costume name."
  [n]
  (boolean
   (cond
     (string? n) (re-matches costume-name-re n)
     (keyword? n) (and (nil? (namespace n)) (re-matches costume-name-re (name n)))
     :else false)))

(defn invalid-name-message
  "The one sentence every refusal of a costume name uses."
  [n]
  (str "Not a costume name: "
       (pr-str (if (keyword? n) (subs (str n) 1) n))
       " (" costume-name-rule ")"))
