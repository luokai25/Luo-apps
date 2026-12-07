//! First-party lexical index primitives for Luo Search.
//! This crate deliberately performs no network access and parses no untrusted HTML.

use std::collections::{BTreeMap, HashMap, HashSet};

const MAX_QUERY_CHARS: usize = 512;
const MAX_QUERY_TERMS: usize = 64;
const MAX_ID_CHARS: usize = 128;
const MAX_TITLE_CHARS: usize = 512;
const MAX_SNIPPET_CHARS: usize = 2_048;
const MAX_BODY_CHARS: usize = 100_000;
const K1: f64 = 1.2;
const B: f64 = 0.75;

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct SearchDocument {
    pub id: String,
    pub url: String,
    pub title: String,
    pub snippet: String,
    pub body: String,
}

#[derive(Clone, Debug, PartialEq)]
pub struct SearchHit {
    pub id: String,
    pub url: String,
    pub title: String,
    pub snippet: String,
    pub score: f64,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum IndexError {
    InvalidId,
    InvalidUrl,
    FieldTooLong,
    EmptyDocument,
    InvalidQuery,
}

#[derive(Clone, Copy, Debug, Default)]
struct TermFrequency {
    title: u32,
    body: u32,
}

#[derive(Clone, Debug)]
struct IndexedDocument {
    document: SearchDocument,
    body_length: usize,
}

#[derive(Default)]
pub struct SearchIndex {
    documents: HashMap<String, IndexedDocument>,
    postings: BTreeMap<String, HashMap<String, TermFrequency>>,
    total_body_terms: usize,
}

impl SearchIndex {
    pub fn new() -> Self { Self::default() }

    pub fn len(&self) -> usize { self.documents.len() }
    pub fn is_empty(&self) -> bool { self.documents.is_empty() }

    /// Insert or replace a document. Replacing an ID first removes its old postings.
    pub fn upsert(&mut self, document: SearchDocument) -> Result<(), IndexError> {
        validate_document(&document)?;

        let title_terms = tokenize(&document.title);
        let body_terms = tokenize(&document.body);
        if title_terms.is_empty() && body_terms.is_empty() {
            return Err(IndexError::EmptyDocument);
        }

        // Validate the complete replacement before removing the existing version.
        // A rejected update must never make a previously indexed page disappear.
        self.remove(&document.id);

        let body_length = body_terms.len();
        let mut frequencies: HashMap<String, TermFrequency> = HashMap::new();
        for term in title_terms {
            frequencies.entry(term).or_default().title += 1;
        }
        for term in body_terms {
            frequencies.entry(term).or_default().body += 1;
        }
        for (term, frequency) in frequencies {
            self.postings.entry(term).or_default().insert(document.id.clone(), frequency);
        }
        self.total_body_terms = self.total_body_terms.saturating_add(body_length);
        self.documents.insert(document.id.clone(), IndexedDocument { document, body_length });
        Ok(())
    }

    pub fn remove(&mut self, id: &str) -> bool {
        let Some(old) = self.documents.remove(id) else { return false };
        let title_terms = tokenize(&old.document.title);
        let body_terms = tokenize(&old.document.body);
        let terms: HashSet<String> = title_terms.into_iter().chain(body_terms).collect();
        for term in terms {
            if let Some(posting) = self.postings.get_mut(&term) {
                posting.remove(id);
                if posting.is_empty() { self.postings.remove(&term); }
            }
        }
        self.total_body_terms = self.total_body_terms.saturating_sub(old.body_length);
        true
    }

    pub fn search(&self, query: &str, limit: usize) -> Result<Vec<SearchHit>, IndexError> {
        if query.chars().count() > MAX_QUERY_CHARS { return Err(IndexError::InvalidQuery); }
        let terms = tokenize(query);
        if terms.is_empty() || terms.len() > MAX_QUERY_TERMS { return Err(IndexError::InvalidQuery); }
        let unique_terms: HashSet<String> = terms.into_iter().collect();
        let document_count = self.documents.len() as f64;
        if document_count == 0.0 { return Ok(Vec::new()); }
        let average_length = (self.total_body_terms as f64 / document_count).max(1.0);
        let mut scores: HashMap<String, f64> = HashMap::new();

        for term in unique_terms {
            let Some(posting) = self.postings.get(&term) else { continue };
            let df = posting.len() as f64;
            let idf = ((document_count - df + 0.5) / (df + 0.5) + 1.0).ln();
            for (id, tf) in posting {
                let Some(indexed) = self.documents.get(id) else { continue };
                let body_tf = tf.body as f64;
                let norm = body_tf + K1 * (1.0 - B + B * indexed.body_length as f64 / average_length);
                let body_score = if body_tf > 0.0 { idf * body_tf * (K1 + 1.0) / norm } else { 0.0 };
                let title_score = idf * tf.title as f64 * 2.5;
                *scores.entry(id.clone()).or_default() += body_score + title_score;
            }
        }

        let mut hits: Vec<SearchHit> = scores.into_iter().filter_map(|(id, score)| {
            let indexed = self.documents.get(&id)?;
            Some(SearchHit {
                id,
                url: indexed.document.url.clone(),
                title: indexed.document.title.clone(),
                snippet: indexed.document.snippet.clone(),
                score,
            })
        }).collect();
        hits.sort_by(|a, b| b.score.total_cmp(&a.score).then_with(|| a.url.cmp(&b.url)));
        hits.truncate(limit.clamp(1, 50));
        Ok(hits)
    }
}

fn validate_document(document: &SearchDocument) -> Result<(), IndexError> {
    if document.id.is_empty() || document.id.chars().count() > MAX_ID_CHARS
        || document.id.chars().any(char::is_control) { return Err(IndexError::InvalidId); }
    let Some(authority_and_path) = document.url.strip_prefix("https://") else {
        return Err(IndexError::InvalidUrl);
    };
    let authority = authority_and_path.split(['/', '?', '#']).next().unwrap_or("");
    if authority.is_empty()
        || authority.contains('@')
        || authority.chars().any(|character| character.is_whitespace() || character.is_control())
        || document.url.chars().any(char::is_control)
    {
        return Err(IndexError::InvalidUrl);
    }
    if document.title.chars().count() > MAX_TITLE_CHARS
        || document.snippet.chars().count() > MAX_SNIPPET_CHARS
        || document.body.chars().count() > MAX_BODY_CHARS { return Err(IndexError::FieldTooLong); }
    Ok(())
}

fn tokenize(input: &str) -> Vec<String> {
    let mut output = Vec::new();
    let mut current = String::new();
    for character in input.chars() {
        if character.is_alphanumeric() {
            for lower in character.to_lowercase() { current.push(lower); }
        } else if !current.is_empty() {
            output.push(std::mem::take(&mut current));
        }
    }
    if !current.is_empty() { output.push(current); }
    output
}

#[cfg(test)]
mod tests {
    use super::*;

    fn doc(id: &str, title: &str, body: &str) -> SearchDocument {
        SearchDocument {
            id: id.into(),
            url: format!("https://example.test/{id}"),
            title: title.into(),
            snippet: format!("Snippet for {title}"),
            body: body.into(),
        }
    }

    #[test]
    fn title_match_ranks_above_body_only_match() {
        let mut index = SearchIndex::new();
        index.upsert(doc("a", "Luo browser security", "independent software")).unwrap();
        index.upsert(doc("b", "General software", "Luo browser security")).unwrap();
        let hits = index.search("LUO browser", 10).unwrap();
        assert_eq!(hits[0].id, "a");
        assert_eq!(hits.len(), 2);
    }

    #[test]
    fn replacing_document_removes_stale_terms() {
        let mut index = SearchIndex::new();
        index.upsert(doc("a", "Old orchid", "orchid flower")).unwrap();
        index.upsert(doc("a", "New mountain", "mountain trail")).unwrap();
        assert!(index.search("orchid", 10).unwrap().is_empty());
        assert_eq!(index.search("mountain", 10).unwrap()[0].id, "a");
        assert_eq!(index.len(), 1);
    }

    #[test]
    fn rejected_empty_replacement_preserves_existing_document() {
        let mut index = SearchIndex::new();
        index.upsert(doc("stable", "Luo Search", "trusted indexed content")).unwrap();

        let mut invalid = doc("stable", "   ", "!!!");
        assert_eq!(index.upsert(invalid.clone()), Err(IndexError::EmptyDocument));
        assert_eq!(index.len(), 1);
        assert_eq!(index.search("trusted", 10).unwrap()[0].id, "stable");

        invalid.body = "replacement content".into();
        index.upsert(invalid).unwrap();
        assert!(index.search("trusted", 10).unwrap().is_empty());
        assert_eq!(index.search("replacement", 10).unwrap()[0].id, "stable");
    }

    #[test]
    fn rejects_non_https_urls_and_oversized_queries() {
        let mut index = SearchIndex::new();
        let mut invalid = doc("a", "title", "body");
        invalid.url = "http://example.test".into();
        assert_eq!(index.upsert(invalid.clone()), Err(IndexError::InvalidUrl));
        invalid.url = "https://".into();
        assert_eq!(index.upsert(invalid.clone()), Err(IndexError::InvalidUrl));
        invalid.url = "https://user:pass@example.test/path".into();
        assert_eq!(index.upsert(invalid), Err(IndexError::InvalidUrl));
        assert_eq!(index.search(&"x".repeat(MAX_QUERY_CHARS + 1), 10), Err(IndexError::InvalidQuery));
    }

    #[test]
    fn remove_cleans_index_and_empty_query_is_rejected() {
        let mut index = SearchIndex::new();
        index.upsert(doc("a", "Luo", "search engine")).unwrap();
        assert!(index.remove("a"));
        assert!(index.is_empty());
        assert!(index.search("   ", 10).is_err());
    }
}
