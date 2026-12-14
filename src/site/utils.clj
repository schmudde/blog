(ns site.utils)

;; Identity

(def same-as
  "Profiles that are also David Schmudde, for schema.org sameAs. Wikidata Q124632605 links back to schmud.de."
  ["https://www.wikidata.org/wiki/Q124632605"
   "https://mastodon.social/@schmudde"
   "https://github.com/schmudde"])

;; Dates

(defn format-date
  "Human-readable date, e.g. November 02, 2026."
  [date]
  (when date (.format (java.text.SimpleDateFormat. "MMMM dd, yyyy") date)))

(defn iso-date
  "yyyy-MM-dd, for <time datetime> attributes and schema.org dates.
  Frontmatter dates arrive as java.util.Date (2022-05-07) or a bare year (1953),
  which is passed through as a string."
  [date]
  (cond
    (nil? date) nil
    (instance? java.util.Date date) (.format (java.text.SimpleDateFormat. "yyyy-MM-dd") date)
    :else (str date)))

;; Content

(defn make-snippet
  "The first figure and first three paragraphs of a rendered post, for abbreviated listings."
  [content]
  (let [matcher (re-matcher #"(?s)<p>(.*?)</p>" content)
        fig-matcher (re-matcher #"(?s)<figure(.*?)</figure>" content)]
    (str (first (re-find fig-matcher))
         (first (re-find matcher))
         (first (re-find matcher))
         (first (re-find matcher)))))

;; Tufte sidenotes

(defn make-sidenote [content id]
  [:span
   [:label {:for id :class "margin-toggle sidenote-number"}]
   [:input {:type "checkbox" :id id :class "margin-toggle"}]
   [:span.sidenote content]])

(defn make-marginnote [content id]
  [:span
   [:label {:for id :class "margin-toggle"} "&#8853;"]
   [:input {:type "checkbox" :id id :class "margin-toggle"}]
   [:span.marginnote content]])
