//! Query the persistent Luo Search index.
//!
//! Usage: cargo run --release -p luo_coordinator --bin luo-search -- -- <data-dir> <query...>

use std::env;
use luo_search::PersistentSearchIndex;

fn main() {
    if let Err(error) = run() {
        eprintln!("Luo Search query failed: {error}");
        std::process::exit(1);
    }
}

fn run() -> Result<(), String> {
    let mut args = env::args().skip(1);
    let data_dir = args.next().ok_or("missing data directory")?;
    let query = args.collect::<Vec<_>>().join(" ");
    if query.trim().is_empty() {
        return Err("missing search query".to_owned());
    }

    let index = PersistentSearchIndex::open(
        std::path::PathBuf::from(data_dir).join("search.idx"),
    )
    .map_err(|error| format!("{error:?}"))?;
    let results = index
        .search(&query, 10)
        .map_err(|error| format!("{error:?}"))?;

    if results.is_empty() {
        println!("No indexed pages matched: {query}");
        return Ok(());
    }
    println!("Luo Search results for: {query}");
    for (position, hit) in results.iter().enumerate() {
        println!("\n{}. {}", position + 1, hit.title);
        println!("   {}", hit.url);
        println!("   {}", hit.snippet);
        println!("   score: {:.4}", hit.score);
    }
    Ok(())
}
