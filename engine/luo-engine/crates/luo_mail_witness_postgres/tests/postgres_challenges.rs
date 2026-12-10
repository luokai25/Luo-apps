use luo_mail_witness_postgres::PostgresWitnessHeadStore;
use std::sync::{Arc, Barrier};
use std::thread;
use std::time::{SystemTime, UNIX_EPOCH};

fn database_url() -> Option<String> {
    std::env::var("LUO_WITNESS_TEST_DATABASE_URL").ok()
}

fn unique_bytes() -> [u8; 32] {
    let nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .expect("system clock after Unix epoch")
        .as_nanos();
    let mut value = [0u8; 32];
    value[..16].copy_from_slice(&nanos.to_be_bytes());
    value[16..20].copy_from_slice(&std::process::id().to_be_bytes());
    value[20..].copy_from_slice(&format!("{:012x}", nanos as u64).as_bytes()[..12]);
    value
}

fn test_window() -> (u64, u64, u64) {
    let now = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .expect("system clock after Unix epoch")
        .as_secs();
    (now, now + 300, now)
}

#[test]
fn postgres_challenge_is_account_and_device_bound_and_single_use() {
    let Some(url) = database_url() else {
        eprintln!("skipping PostgreSQL integration test: LUO_WITNESS_TEST_DATABASE_URL is unset");
        return;
    };
    let store = PostgresWitnessHeadStore::connect(&url).expect("connect to test PostgreSQL");
    store
        .apply_migrations()
        .expect("apply versioned migrations");

    let account = unique_bytes();
    let other_account = unique_bytes();
    let device_fingerprint = unique_bytes();
    let other_device_fingerprint = unique_bytes();
    let challenge = unique_bytes();
    let (issued, expires, now) = test_window();
    store
        .issue_challenge(
            &account,
            &device_fingerprint,
            &challenge,
            issued,
            expires,
            now,
        )
        .expect("issue challenge");

    assert!(!store
        .consume_challenge(
            &other_account,
            &device_fingerprint,
            &challenge,
            issued,
            expires,
            now,
        )
        .expect("wrong-account consume is a normal miss"));
    assert!(!store
        .consume_challenge(
            &account,
            &other_device_fingerprint,
            &challenge,
            issued,
            expires,
            now,
        )
        .expect("wrong-device consume is a normal miss"));
    assert!(!store
        .consume_challenge(
            &account,
            &device_fingerprint,
            &challenge,
            issued,
            expires - 1,
            now,
        )
        .expect("altered-expiry consume is a normal miss"));
    assert!(store
        .consume_challenge(
            &account,
            &device_fingerprint,
            &challenge,
            issued,
            expires,
            now,
        )
        .expect("first valid consume"));
    assert!(!store
        .consume_challenge(
            &account,
            &device_fingerprint,
            &challenge,
            issued,
            expires,
            now,
        )
        .expect("replay is a normal miss"));
}

#[test]
fn concurrent_postgres_challenge_consumption_has_one_winner() {
    let Some(url) = database_url() else {
        eprintln!("skipping PostgreSQL integration test: LUO_WITNESS_TEST_DATABASE_URL is unset");
        return;
    };
    let setup = PostgresWitnessHeadStore::connect(&url).expect("connect to test PostgreSQL");
    setup
        .apply_migrations()
        .expect("apply versioned migrations");

    let account = unique_bytes();
    let device_fingerprint = unique_bytes();
    let challenge = unique_bytes();
    let (issued, expires, now) = test_window();
    setup
        .issue_challenge(
            &account,
            &device_fingerprint,
            &challenge,
            issued,
            expires,
            now,
        )
        .expect("issue challenge");

    let barrier = Arc::new(Barrier::new(3));
    let mut workers = Vec::new();
    for _ in 0..2 {
        let url = url.clone();
        let barrier = Arc::clone(&barrier);
        workers.push(thread::spawn(move || {
            let store =
                PostgresWitnessHeadStore::connect(&url).expect("connect concurrent witness client");
            barrier.wait();
            store
                .consume_challenge(
                    &account,
                    &device_fingerprint,
                    &challenge,
                    issued,
                    expires,
                    now,
                )
                .expect("consume challenge")
        }));
    }
    barrier.wait();
    let winners = workers
        .into_iter()
        .map(|worker| worker.join().expect("worker thread"))
        .filter(|won| *won)
        .count();
    assert_eq!(winners, 1, "exactly one concurrent consumer must win");
}
