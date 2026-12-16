# Stock Compixel loader check (Linux x64)

Uses pinned, unmodified public CompixelUI loader source and Compixel runtime 1.4.0. The workflow checks the official distribution before building Skia. It then repacks a test-only runtime with the freshly sealed candidate native and a matching digest, without modifying Compixel sources or publishing inputs or binaries.

The final comparison alternates two candidate and two official JVMs with fresh caches. It checks the actual mapped library path and SHA-256, then compares layout metrics, decoded pixels and PNG byte for byte. Includes multilingual shaping, CPU raster/SVG, and real Compose BasicText with a graphics layer.

Does not certify game or GPU behavior, frame time, full ABI, or six-platform size. The test JAR retains the original stream and its size is not a release estimate.
