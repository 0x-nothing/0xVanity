use rand::{rngs::OsRng, RngCore};
use secp256k1::{PublicKey, Secp256k1, SecretKey};
use std::env;
use std::fs::OpenOptions;
use std::io::Write;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::thread;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};
use tiny_keccak::{Hasher, Keccak};

#[derive(Clone)]
struct Config {
    prefix: String,
    suffix: String,
    threads: usize,
    batch: u64,
    out: String,
}

#[derive(Clone)]
struct FoundResult {
    address: String,
    private_key: String,
}

#[derive(Clone)]
enum Matcher {
    Bytes {
        prefix: Vec<u8>,
        suffix: Vec<u8>,
    },
    Hex {
        prefix: String,
        suffix: String,
    },
}

fn main() {
    let config = parse_args(env::args().skip(1).collect());

    validate_hex_pattern(&config.prefix, "prefix");
    validate_hex_pattern(&config.suffix, "suffix");

    if config.prefix.len() + config.suffix.len() > 40 {
        eprintln!("Combined prefix + suffix length cannot exceed 40 hex characters.");
        std::process::exit(1);
    }

    let expected = 16_u128.pow((config.prefix.len() + config.suffix.len()) as u32);
    let matcher = compile_matcher(&config.prefix, &config.suffix);
    println!("Threads: {}", config.threads);
    println!("Target : 0x{}...{}", config.prefix, config.suffix);
    println!("Batch  : {}", config.batch);
    println!("Output : {}", config.out);
    println!("Expected average attempts: {}", format_u128(expected));

    let total_counter = Arc::new(AtomicU64::new(0));
    let stop_flag = Arc::new(AtomicBool::new(false));
    let found_result = Arc::new(Mutex::new(None::<FoundResult>));

    let monitor_counter = Arc::clone(&total_counter);
    let monitor_stop = Arc::clone(&stop_flag);
    let monitor_handle = thread::spawn(move || monitor_loop(monitor_counter, monitor_stop));

    let mut handles = Vec::with_capacity(config.threads);
    for thread_index in 0..config.threads {
        let worker_config = config.clone();
        let worker_matcher = matcher.clone();
        let worker_counter = Arc::clone(&total_counter);
        let worker_stop = Arc::clone(&stop_flag);
        let worker_found = Arc::clone(&found_result);

        handles.push(thread::spawn(move || {
            worker_loop(
                worker_config,
                worker_matcher,
                worker_counter,
                worker_stop,
                worker_found,
                thread_index as u64,
            )
        }));
    }

    for handle in handles {
        let _ = handle.join();
    }

    stop_flag.store(true, Ordering::Relaxed);
    let _ = monitor_handle.join();

    let result = found_result
        .lock()
        .expect("failed to lock found result")
        .clone();

    match result {
        Some(found) => {
            write_found(&config, &found);
            println!();
            println!("FOUND");
            println!("Address   : {}", found.address);
            println!("PrivateKey: {}", found.private_key);
            println!("Saved to  : {}", config.out);
        }
        None => {
            eprintln!("Stopped without finding a match.");
            std::process::exit(1);
        }
    }
}

fn parse_args(args: Vec<String>) -> Config {
    let mut config = Config {
        prefix: String::new(),
        suffix: String::from("00000000"),
        threads: num_cpus::get(),
        batch: 20_000,
        out: String::from("vanity-found.txt"),
    };

    let mut i = 0;
    while i < args.len() {
        let arg = &args[i];
        let next = args.get(i + 1);

        match (arg.as_str(), next) {
            ("--prefix", Some(value)) => {
                config.prefix = normalize_hex(value);
                i += 2;
            }
            ("--suffix", Some(value)) => {
                config.suffix = normalize_hex(value);
                i += 2;
            }
            ("--threads", Some(value)) => {
                if let Ok(parsed) = value.parse::<usize>() {
                    config.threads = parsed.max(1);
                }
                i += 2;
            }
            ("--batch", Some(value)) => {
                if let Ok(parsed) = value.parse::<u64>() {
                    config.batch = parsed.max(100);
                }
                i += 2;
            }
            ("--out", Some(value)) => {
                config.out = value.clone();
                i += 2;
            }
            ("--help", _) | ("-h", _) => {
                print_help();
                std::process::exit(0);
            }
            _ => {
                eprintln!("Unknown or incomplete argument: {}", arg);
                print_help();
                std::process::exit(1);
            }
        }
    }

    config
}

fn print_help() {
    println!("Usage:");
    println!("  cargo run --release -- --suffix 00000000");
    println!();
    println!("Options:");
    println!("  --prefix <hex>   Match beginning of address after 0x");
    println!("  --suffix <hex>   Match end of address after 0x");
    println!("  --threads <n>    Number of worker threads");
    println!("  --batch <n>      Progress flush interval per worker");
    println!("  --out <file>     Output file for found wallet");
}

fn normalize_hex(value: &str) -> String {
    value.trim().trim_start_matches("0x").to_ascii_lowercase()
}

fn validate_hex_pattern(value: &str, field_name: &str) {
    if value.chars().all(|c| c.is_ascii_hexdigit()) {
        return;
    }

    eprintln!("{field_name} must contain only hex characters 0-9 and a-f.");
    std::process::exit(1);
}

fn worker_loop(
    config: Config,
    matcher: Matcher,
    total_counter: Arc<AtomicU64>,
    stop_flag: Arc<AtomicBool>,
    found_result: Arc<Mutex<Option<FoundResult>>>,
    thread_index: u64,
) {
    let secp = Secp256k1::new();
    let mut local_counter = 0_u64;
    let mut address_bytes = [0_u8; 20];
    let mut candidate = random_start_key(thread_index);
    let stride = config.threads as u64;

    while !stop_flag.load(Ordering::Relaxed) {
        let secret = match SecretKey::from_slice(&candidate) {
            Ok(secret) => secret,
            Err(_) => {
                add_stride_be(&mut candidate, stride);
                continue;
            }
        };

        secret_key_to_address_bytes(&secp, &secret, &mut address_bytes);
        local_counter += 1;

        if local_counter >= config.batch {
            total_counter.fetch_add(local_counter, Ordering::Relaxed);
            local_counter = 0;
        }

        if address_matches(&address_bytes, &matcher) {
            if local_counter > 0 {
                total_counter.fetch_add(local_counter, Ordering::Relaxed);
            }

            let found = FoundResult {
                address: format!("0x{}", hex::encode(address_bytes)),
                private_key: format!("0x{}", hex::encode(secret.secret_bytes())),
            };

            let mut guard = found_result.lock().expect("failed to lock found result");
            if guard.is_none() {
                *guard = Some(found);
                stop_flag.store(true, Ordering::Relaxed);
            }
            return;
        }

        add_stride_be(&mut candidate, stride);
    }

    if local_counter > 0 {
        total_counter.fetch_add(local_counter, Ordering::Relaxed);
    }
}

fn secret_key_to_address_bytes(
    secp: &Secp256k1<secp256k1::All>,
    secret: &SecretKey,
    out_address: &mut [u8; 20],
) {
    let public = PublicKey::from_secret_key(secp, secret);
    let uncompressed = public.serialize_uncompressed();
    let mut output = [0_u8; 32];
    let mut keccak = Keccak::v256();
    keccak.update(&uncompressed[1..]);
    keccak.finalize(&mut output);
    out_address.copy_from_slice(&output[12..]);
}

fn compile_matcher(prefix: &str, suffix: &str) -> Matcher {
    if prefix.len() % 2 == 0 && suffix.len() % 2 == 0 {
        Matcher::Bytes {
            prefix: hex::decode(prefix).expect("invalid prefix hex"),
            suffix: hex::decode(suffix).expect("invalid suffix hex"),
        }
    } else {
        Matcher::Hex {
            prefix: prefix.to_owned(),
            suffix: suffix.to_owned(),
        }
    }
}

fn address_matches(address: &[u8; 20], matcher: &Matcher) -> bool {
    match matcher {
        Matcher::Bytes { prefix, suffix } => {
            (prefix.is_empty() || address.starts_with(prefix))
                && (suffix.is_empty() || address.ends_with(suffix))
        }
        Matcher::Hex { prefix, suffix } => {
            let encoded = hex::encode(address);
            encoded.starts_with(prefix) && encoded.ends_with(suffix)
        }
    }
}

fn random_start_key(thread_index: u64) -> [u8; 32] {
    let mut key = [0_u8; 32];
    OsRng.fill_bytes(&mut key);
    add_stride_be(&mut key, thread_index);
    key
}

fn add_stride_be(value: &mut [u8; 32], increment: u64) {
    let mut carry = increment;

    for byte in value.iter_mut().rev() {
        let sum = (*byte as u64) + (carry & 0xff);
        *byte = (sum & 0xff) as u8;
        carry = (carry >> 8) + (sum >> 8);

        if carry == 0 {
            return;
        }
    }
}

fn monitor_loop(total_counter: Arc<AtomicU64>, stop_flag: Arc<AtomicBool>) {
    let started = Instant::now();
    let mut last_total = 0_u64;

    while !stop_flag.load(Ordering::Relaxed) {
        thread::sleep(Duration::from_secs(1));
        let total = total_counter.load(Ordering::Relaxed);
        let rate = total.saturating_sub(last_total);
        last_total = total;

        println!(
            "Speed: {} addr/s | Checked~ {} | Elapsed: {}s",
            format_u64(rate),
            format_u64(total),
            started.elapsed().as_secs()
        );
    }
}

fn write_found(config: &Config, found: &FoundResult) {
    let timestamp = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_else(|_| Duration::from_secs(0))
        .as_secs();

    let mut file = OpenOptions::new()
        .create(true)
        .append(true)
        .open(&config.out)
        .expect("failed to open output file");

    writeln!(file, "address={}", found.address).expect("failed to write address");
    writeln!(file, "privateKey={}", found.private_key).expect("failed to write private key");
    writeln!(file, "prefix={}", config.prefix).expect("failed to write prefix");
    writeln!(file, "suffix={}", config.suffix).expect("failed to write suffix");
    writeln!(file, "unixTime={}", timestamp).expect("failed to write timestamp");
    writeln!(file).expect("failed to write separator");
}

fn format_u64(value: u64) -> String {
    format_u128(value as u128)
}

fn format_u128(value: u128) -> String {
    let bytes = value.to_string().into_bytes();
    let len = bytes.len();
    let mut out = String::with_capacity(len + len / 3);

    for (index, byte) in bytes.iter().enumerate() {
        if index > 0 && (len - index) % 3 == 0 {
            out.push(',');
        }
        out.push(*byte as char);
    }

    out
}
