# Linux x64 replacement in a solid six-native package

Both temporary archives use the same fixed seven data files, order, tar metadata, inline SHA-256 manifest and single-thread 128 MiB XZ settings. The reference comes from six pinned official Skiko 0.156.1 Maven distributions; one Windows ICU file is included only after comparing the original copies byte-for-byte. The counterfactual changes only the Linux x64 library, using the actual freshly linked -Os candidate. Preflight validates the pinned corpus and XZ settings before the expensive build.

Reported encode time includes archive writes and flush; each decode extracts every member to a new directory and rehashes all seven data files. Durations are from a shared runner, not a hardware guarantee. This is an archive-format comparison, not a new D1S/original-exact record, a matched release-toolchain flag study, or a claim about compatibility. No binaries or archives are published.
