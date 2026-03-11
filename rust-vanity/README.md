# Rust Vanity ETH Address Generator

Native CPU brute-force tool for Ethereum/ERC20 vanity addresses.

Default target:

```bash
cargo run --release -- --suffix 00000000
```

Examples:

```bash
cargo run --release -- --suffix 00000000 --threads 16 --batch 20000
cargo run --release -- --prefix dead --suffix 0000 --threads 12
```

Build release binary:

```bash
cargo build --release
```

Then run:

```bash
.\target\release\rust-vanity.exe --suffix 00000000 --threads 16
```

Notes:

- Ethereum and ERC20 use the same address format.
- This tool searches using only `private key -> public key -> address` for maximum speed.
- It does not generate a seed phrase because BIP39/BIP32 derivation is slower.
- Average attempts for suffix `00000000` is `16^8 = 4,294,967,296`.
