# libinfinicore

Resource contracts and Android support extracted from libinfinistore. This library
contains provider-neutral resource identities, capability and error types,
stream/block adapters, guarded content replacement and recovery, the bounded disk
cache, diagnostics, MIME identification, and Android local/SAF adapters. Generic
transfer planning and coordination work against `StorageProvider` interfaces.
It contains no remote clients, torrent engine, mounted filesystem implementation,
or application UI. Existing `com.infinifolder.*` package names are retained for
source compatibility; these classes belong to this library, not the application.

`AndroidStorageProvider` routes local and granted `content://` references through
Android. `ProviderStreams` translates owned backend handles into libinfinistream
contracts. A caller must close each returned stream/device. Capability results
retain supported, unsupported, and unknown states; permission and I/O failures
are not an invitation to fall back to a less restrictive path.

`FileSystemInfo` reports `availableBytes` and `totalBytes` independently when a
provider can identify them. Unknown capacity remains `null`; implementations do
not estimate it from directory contents. Android local and recognized external
storage paths use `StatFs`, while mounted filesystem adapters may report the
capacity available from their on-disk metadata.

Applications normally use libinfiniselect for external storage selection.
This support library exists for the shared viewer UI and Infinifolder internals;
libinfiniselect does not depend on it.

## Standalone build

Install JDK 17 or 21, Python 3, Android SDK platform 36 and build tools 35.0.0.
Set `ANDROID_HOME` to the SDK, or set `sdk.dir` in this checkout's untracked
`local.properties`. Dependencies are pinned in `dependencies.lock.json`.

```sh
python3 scripts/fetch-dependencies.py
./gradlew :core-android:assembleDebug :core-android:testDebugUnitTest
```

Only libinfinistream is fetched. No sibling checkout is used. Original source
provenance is gretchycat/libinfinistore (the extraction is recorded in its Git
history). Original code is licensed under MIT; see LICENSE.md. Third-party license
terms continue to apply.

## Separation audit update

Original resource types and package names are retained. Core is the owner of the extracted platform support; no classes are copied back into Store. Exception types used by backend implementations are explicit public contracts.

## Compressed format identity

Registered format validators run before generic compressor classification for compressed files/streams. A verified SVGZ image can therefore retain its image identity while arbitrary gzip remains a compressed container. Core continues to depend only on Stream and its declared platform/compression adapters; image validation remains in Canvas through the capability interface.

Amiga IFF image identity recognizes ILBM/PBM, ACBM, RGB8/RGBN and DEEP/TVPP forms
by their FORM/chunk headers, including extensionless files. Extension associations
cover common HAM, DCTV, SHAM, multipalette, Blitter-library and FCY/icon/bank names;
Canvas remains the image decoder and thumbnail renderer. A reversed outer FORM
length is accepted only when its little-endian value exactly matches the resource
length, and a small outer-length overrun is accepted only when chunk data fits.

ARJ identification requires a complete main header with valid length, main-header
file type and CRC32. The two-byte marker alone is insufficient. Numbered ARJ
volume suffixes overlap other file types and remain filename candidates only;
callers must verify content before automatically browsing a container.

## Decoder memory budgets

`DecoderMemory` supplies the shared XZ/LZMA and Commons 7z memory limit. The
dictionary allowance is one quarter of the Java heap, clamped to 16–128 MiB,
plus 1 MiB for decoder bookkeeping. The total per-decoder limit is 17–129 MiB;
this is independent of the disposable disk cache and does not guarantee that
several concurrent decoders fit in memory. Larger dictionaries still fail.
A 64 MiB LZMA2 dictionary needs 65570 KiB with the pinned XZ decoder, so a
65536 KiB total limit rejected valid archives. Generated XZ regression fixtures
cover that boundary and rejection of an oversized dictionary.

The 96 MiB archive report (98338 KiB required) exceeded the former 65 MiB cap.
Generated decoder checks now cover 64/96/128 MiB dictionaries and rejection of
256 MiB dictionaries. Smaller heaps retain a proportionally smaller budget.

Cache allocation recreates a removed disposable cache root while the process remains alive. Failed root/entry creation records filesystem free space; this is distinct from budget exhaustion. Idle completed copies remain eligible for LRU eviction before capacity errors, while active leases and unfinished edits remain protected.

InfiniFolder `.iflink` metadata preserves optional `infiniPlaySystem` across JSON read/write. It identifies the last successfully used emulator system for icon presentation; it does not grant source access or select an engine.

## Foreground cache staging progress

`DiskCache.withStagingProgress(observer) { work() }` observes synchronous cache
materialization on the calling thread, including nested provider calls. The
observer receives name, copied bytes and nullable expected length before copying,
at bounded intervals, and after a complete copy. Cache hits emit no transfer.
Exceptions from the observer abort staging and remove its incomplete lease.
Nested scopes restore the previous observer on every exit; other threads and
background thumbnail readers are unaffected. Hosts own progress UI and may combine
this scope with `RecoveryCancellation.withCancellation` for operation cancellation.
