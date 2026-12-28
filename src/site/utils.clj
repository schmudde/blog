(ns site.utils
  (:require [clojure.edn :as edn]
            [clojure.string :as str]))

;; Identity

(def same-as
  "Profiles that are also David Schmudde, for schema.org sameAs. Wikidata Q124632605 links back to schmud.de."
  ["https://www.wikidata.org/wiki/Q124632605"
   "https://merveilles.town/@schmudde"
   "https://github.com/schmudde"
   "https://orcid.org/0000-0001-9223-3562"
   "https://bsky.app/profile/schmudde.bsky.social"])

(defn rel-me-urls
  "Profile URLs from src/site/elsewhere.edn that get rel=\"me\" (the default unless a
  link sets :rel), Every page carries them as <link rel=\"me\"> in <head>.
  Mastodon's verified link and IndieAuth look for them on the home page."
  []
  (for [{:keys [links]} (:profiles (edn/read-string (slurp "src/site/elsewhere.edn")))
        {:keys [url] :as link} links
        :when (and (= "me" (get link :rel "me"))
                   (not (str/starts-with? url "mailto:")))]
    url))

;; Dates

(defn format-date
  "Human-readable date, e.g. November 02, 2026. Takes a java.util.Date (frontmatter)
  or a java.time date (parse-date-string, parse-rfc1123)."
  [date]
  (cond
    (nil? date) nil
    (instance? java.util.Date date) (.format (java.text.SimpleDateFormat. "MMMM dd, yyyy") date)
    :else (.format (java.time.format.DateTimeFormatter/ofPattern "MMMM dd, yyyy") date)))

(defn parse-date-string
  "A java.time date from an ISO timestamp with an offset (2026-11-03T17:53:23Z, as
  webmention.io sends), one without (2024-02-08T10:47:48, as some sites publish),
  or a plain yyyy-MM-dd (as in src/site/elsewhere.edn); nil if none fit."
  [s]
  (when (string? s)
    (some (fn [parse] (try (parse s) (catch Exception _ nil)))
          [#(java.time.OffsetDateTime/parse %)
           #(java.time.LocalDateTime/parse %)
           #(.atStartOfDay (java.time.LocalDate/parse %))])))

(defn parse-rfc1123
  "A java.time date from an RSS pubDate (Wed, 16 Dec 2026 10:41:02 +0000), or nil."
  [s]
  (when (string? s)
    (try (java.time.ZonedDateTime/parse s java.time.format.DateTimeFormatter/RFC_1123_DATE_TIME)
         (catch Exception _ nil))))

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

(defn obfuscate
  "s as decimal HTML entities, so scrapers don't read a plain email address
  (the same trick content/pages/about.md uses). Hiccup 1.0.5 leaves element text
  alone but escapes attribute values, so an obfuscated href must be written as a
  raw HTML string, not a Hiccup attribute (see site.elsewhere/profile-link)."
  [s]
  (apply str (map #(str "&#" (int %) ";") s)))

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
