package io.github.bittahbandit1.openhex;

import android.content.Context;
import in.dragonbra.javasteam.depotdownloader.*;
import in.dragonbra.javasteam.depotdownloader.data.*;
import in.dragonbra.javasteam.enums.EResult;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesCloudSteamclient.*;
import in.dragonbra.javasteam.steam.authentication.*;
import in.dragonbra.javasteam.steam.handlers.steamapps.License;
import in.dragonbra.javasteam.steam.handlers.steamapps.callback.LicenseListCallback;
import in.dragonbra.javasteam.steam.handlers.steamuser.*;
import in.dragonbra.javasteam.steam.handlers.steamuser.callback.*;
import in.dragonbra.javasteam.steam.steamclient.SteamClient;
import in.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackManager;
import in.dragonbra.javasteam.steam.steamclient.callbacks.*;
import in.dragonbra.javasteam.steam.steamclient.configuration.SteamConfiguration;
import in.dragonbra.javasteam.types.DepotManifest;
import in.dragonbra.javasteam.util.log.*;
import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import okhttp3.OkHttpClient;

/**
 * Signs in to Steam and downloads the owner's copy of the game, with the open-source JavaSteam library.
 * Signing in is by QR code: the person approves it in the Steam app on their phone and never types a password here.
 */
final class Steam {
    static final int APP = 329440;
    static {   // Android's own "BC" security provider is cut down (no SHA-1); JavaSteam needs the full one
        java.security.Security.removeProvider("BC"); java.security.Security.addProvider(new org.bouncycastle.jce.provider.BouncyCastleProvider());
    }
    private final Token token; private volatile boolean stopped, signingIn, online, connected; private volatile long onlineAt, offlineAt, waitUntil; private volatile SteamClient client; private SteamUser user;
    private volatile List<License> licenses; private volatile Problem failure; private volatile DepotDownloader downloader; 
    private final Set<Integer> skipped = ConcurrentHashMap.newKeySet();   // parts the library left out in this pass because Steam did not answer

    /** Quiet: for the save's sync. Uses the saved sign-in or none, leaves the setup screen alone, and gives up soon when Steam can't be reached. */
    private final boolean quiet; private volatile OkHttpClient http; private volatile int cell;
    Steam(Context c) { this(c, false); }
    Steam(Context c, boolean quiet) { token = new Token(c); this.quiet = quiet; }
    private void step(String t, String d) { if (!quiet) State.step(t, d); }
    void stop() { stopped = true; State.qr = null; try { DepotDownloader d = downloader; if (d != null) d.close(); SteamClient k = client; if (k != null) k.disconnect(); } catch (Exception ignored) { } }

    private final LogListener LOG = new LogListener() {
        public void onLog(Class<?> c, String m, Throwable t) { }
        public void onError(Class<?> c, String m, Throwable t) { if (m != null && m.contains("Skipping depot ")) try { skipped.add(Integer.parseInt(m.substring(m.lastIndexOf(' ') + 1).trim())); } catch (NumberFormatException ignored) { } Journal.w("Steam, " + c.getSimpleName() + ": " + m, t); }
    };

    private static okhttp3.Dispatcher many() { okhttp3.Dispatcher d = new okhttp3.Dispatcher(); d.setMaxRequests(64); d.setMaxRequestsPerHost(12); return d; }
    private void connect() throws Problem {
        LogManager.removeListener(LOG); LogManager.addListener(LOG);
        if (licenses == null) step("Connecting to Steam", ""); online = connected = false; offlineAt = System.currentTimeMillis();
        SteamConfiguration cfg = SteamConfiguration.create(b -> b.withHttpClient(http = new OkHttpClient.Builder().dispatcher(many()).connectionPool(new okhttp3.ConnectionPool(48, 1, TimeUnit.MINUTES)).connectTimeout(10, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(30, TimeUnit.SECONDS).build()));
        SteamClient c = client = new SteamClient(cfg); CallbackManager m = new CallbackManager(c); user = c.getHandler(SteamUser.class); int[] lost = {0};
        m.subscribe(ConnectedCallback.class, x -> { if (client != c) return; connected = true; if (!signingIn) new Thread(this::signIn, "sign-in").start(); });
        m.subscribe(DisconnectedCallback.class, x -> {
            if (stopped || failure != null || client != c) return;
            connected = false;
            if (online) { online = false; offlineAt = System.currentTimeMillis(); Journal.i("Steam: connection lost, connecting again"); }
            if (licenses == null && !signingIn && waitUntil == 0 && ++lost[0] > 12) { failure = new Problem("network", "Could not reach Steam. Check the internet connection and try again."); return; }
            new Thread(() -> { try { Thread.sleep(Math.max(3000, waitUntil - System.currentTimeMillis())); if (!stopped && client == c) c.connect(); } catch (InterruptedException ignored) { } }).start();
        });
        m.subscribe(LoggedOffCallback.class, x -> {
            Journal.i("Steam: signed off by Steam: " + x.getResult()); online = false; offlineAt = System.currentTimeMillis();
            if (x.getResult() == EResult.LogonSessionReplaced || x.getResult() == EResult.LoggedInElsewhere) token.session(true);
        });
        m.subscribe(LoggedOnCallback.class, x -> {
            EResult r = x.getResult(); if (r == EResult.OK) { State.qr = null; waitUntil = 0; cell = x.getCellID(); token.accepted(); return; }
            Journal.w("Steam: sign-in refused: " + r + ", " + x.getExtendedResult(), null);
            if (r == EResult.ServiceUnavailable || r == EResult.TryAnotherCM || r == EResult.Busy || r == EResult.Timeout || r == EResult.NoConnection || signingIn) return;   // it reconnects
            boolean limit = r == EResult.RateLimitExceeded || r == EResult.AccountLoginDeniedThrottle; int n = token.refused() + (limit ? 0 : 1);
            // An older sign-in may really have ended: ask for a new code. One that was approved just now is good, and "invalid password" then
            // means that Steam blocks sign-ins for a while (after many in a short time). Trying again soon only makes that longer.
            if (!limit && (token.worked() || r == EResult.Expired || r == EResult.Revoked || n >= 4)) { Journal.i("Steam: the saved sign-in no longer works"); token.clear(); return; }
            token.refused(n, System.currentTimeMillis() + 30 * 60000L); hold();
        });
        m.subscribe(LicenseListCallback.class, x -> { if (x.getResult() == EResult.OK) { licenses = x.getLicenseList(); lost[0] = 0; onlineAt = System.currentTimeMillis(); online = true; } else failure = new Problem("steam", "Steam did not say which games this account owns. Try again."); });
        Thread pump = new Thread(() -> { while (!stopped && client == c) m.runWaitCallbacks(1000L); }, "steam-callbacks"); pump.setDaemon(true); pump.start();
        c.connect();
    }
    private boolean awaitConnection() { for (int i = 0; i < 240 && !stopped && !connected; i++) sleep(500); return connected && !stopped; }
    /** True while Steam should be left alone. The next connection is made when the time is over. */
    private boolean hold() {
        long u = token.until(), now = System.currentTimeMillis(); if (u <= now || u > now + 24 * 3600000L) return false;
        if (quiet) { failure = new Problem("wait", "Steam is not taking sign-ins right now."); return true; }
        waitUntil = u; String at = new java.text.SimpleDateFormat("HH:mm", Locale.US).format(new Date(u)); Journal.i("Steam: waiting until " + at + " before signing in");
        if (licenses == null) step("Waiting for Steam", "Steam is blocking new sign-ins for a while, after many in a short time. Your sign-in is saved. The next try is at " + at + ", by itself."); return true;
    }
    private void signIn() {
        signingIn = true;
        try {
            String name = token.name(), t = token.token();
            if (t == null && quiet) { failure = new Problem("signin", "Steam wants you to sign in again."); return; }
            if (t == null) { AuthPollResult p = scan(); if (p == null) return; name = p.getAccountName(); t = p.getRefreshToken(); token.save(name, t); Journal.i("Steam: code approved, " + Token.about(t)); }
            if (hold()) { signingIn = false; client.disconnect(); return; }
            if (!awaitConnection()) return;
            if (licenses == null) step("Signing in to Steam", name);
            LogOnDetails l = new LogOnDetails(); l.setUsername(name); l.setAccessToken(t); l.setShouldRememberPassword(true); l.setLoginID(token.session(false)); signingIn = false; user.logOn(l);
        } catch (Exception e) { Journal.w("Steam: sign-in", e); State.qr = null; if (!stopped) client.disconnect(); }
        finally { signingIn = false; }
    }
    /** Shows the code and waits until it is approved. The same code stays valid when the connection drops; Steam says when it has run out. */
    private AuthPollResult scan() {
        step("Sign in to Steam", "Open the Steam app on your phone, choose Steam Guard, then Scan a QR code.");
        QrAuthSession s = null;
        while (!stopped) {
            try {
                if (!awaitConnection()) { sleep(1000); continue; }
                if (s == null) {
                    AuthSessionDetails d = new AuthSessionDetails(); d.deviceFriendlyName = "OpenHex on " + android.os.Build.MODEL; d.persistentSession = true;
                    s = client.getAuthentication().beginAuthSessionViaQR(d).get(15, TimeUnit.SECONDS); s.setChallengeUrlChanged(q -> State.qr = q.getChallengeUrl()); State.qr = s.getChallengeUrl();
                }
                // the library's own waiting loop asks every 5 milliseconds instead of seconds, and Steam then drops the connection
                sleep((long) (Math.max(3f, s.getPollingInterval()) * 1000)); if (stopped) break;
                AuthPollResult p = s.pollAuthSessionStatus().get(15, TimeUnit.SECONDS); if (p != null) { State.qr = null; return p; }
            } catch (ExecutionException e) {
                if (e.getCause() instanceof AuthenticationException) { Journal.i("Steam: the code ran out (" + ((AuthenticationException) e.getCause()).getResult() + "), showing a new one"); s = null; sleep(2000); } else sleep(1000);
            } catch (Exception e) { sleep(1000); }   // no answer: the connection dropped, ask again when it is back
        }
        State.qr = null; return null;
    }

    /** Waits until this is signed in to Steam; starts over with a new connection when the old one does not come back. */
    private void ready() throws Problem {
        if (client == null) connect();
        for (long since = System.currentTimeMillis(), begun = since, tries = 0; !online && !stopped; pause()) {
            if (quiet && System.currentTimeMillis() - begun > 20000) throw new Problem("network", "Could not reach Steam.");
            if (State.qr != null || signingIn || waitUntil > System.currentTimeMillis()) since = System.currentTimeMillis();   // the person is still scanning
            if (System.currentTimeMillis() - since < 45000) continue;
            if (++tries > 6) throw new Problem("network", "Could not reach Steam. Check the internet connection and try again.");
            Journal.i("Steam: no answer, starting a new connection"); SteamClient old = client; client = null; try { old.disconnect(); } catch (Exception ignored) { } connect(); since = System.currentTimeMillis();
        }
    }
    /** Gets the list of the game's parts, with their sizes; keeps trying through dropped connections. */
    private long list(File folder, Map<Integer, Long> size) throws Problem {
        for (int i = 0; !stopped; i++) {
            ready(); if (stopped) return 0;
            long got = pass(folder, size, true, 0); if (stopped) return 0;
            boolean exe = false, data = false;   // the game's program and its data must both be in the list
            File[] l = new File(folder, ".DepotDownloader").listFiles((d, n) -> n.endsWith(".manifest"));
            if (l != null) for (File f : l) { DepotManifest m = DepotManifest.loadFromFile(f.getPath()); if (m == null) continue; size.put(m.getDepotID(), m.getTotalUncompressedSize());
                for (in.dragonbra.javasteam.types.FileData x : m.getFiles()) { String n = x.getFileName().replace('\\', '/').toLowerCase(Locale.ROOT); exe |= n.equals(Files.EXE); data |= n.equals(Files.DATA); } }
            if (got >= 0 && exe && data) break;
            if (i >= 8) throw new Problem("steam", "Steam did not provide the list of files. Try again in a few minutes.");
            Journal.i("Steam: the list is not complete yet, trying again"); step("Getting the list of files", "Steam is slow to answer, trying again"); sleep(4000);
        }
        long total = 0; for (long n : size.values()) total += n; return total;
    }
    private void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { stopped = true; } }
    private void pause() throws Problem { if (failure != null) throw failure; try { Thread.sleep(500); } catch (InterruptedException e) { stopped = true; } }

    /** Signs in, checks that the account has the game and gets the list of its files, into a temporary folder. Never touches an installed game. */
    void check(File temp) throws Problem, IOException {
        ready(); if (stopped) return;
        try {
            Files.delete(temp); temp.mkdirs(); step("Checking that this account has the game", ""); Map<Integer, Long> size = new ConcurrentHashMap<>();
            long total = list(temp, size); if (stopped) return;
            Journal.i("Steam: parts and sizes " + size);
            // the smallest part of the game over 1 MB as a trial
            int part = 0; long bytes = Long.MAX_VALUE; for (Map.Entry<Integer, Long> e : size.entrySet()) if (e.getValue() > 1_000_000 && e.getValue() < bytes) { part = e.getKey(); bytes = e.getValue(); }
            if (bytes < 400_000_000L && Files.free(temp) > 1_000_000_000L) {
                size.keySet().retainAll(Collections.singleton(part)); long got = 0, again = -1;
                for (int k = 0; k < 6 && again != 0; k++) { ready(); if (stopped) return; again = pass(temp, size, false, part); if (stopped) return; if (again > 0) got += again; }
                Journal.i("Steam: trial download of part " + part + ", " + bytes + " bytes: fetched " + got + ", missing or wrong afterwards " + again);
                if (again != 0) throw new Problem("network", "Signed in, but a trial download did not work. Check the connection and try again.");
            }
            State.note = "Steam works: signed in as " + token.name() + ", and a trial download worked. The whole game is " + Files.gb(total) + ". Your installed game was not changed.";
            user.logOff(); stopped = true; client.disconnect();
        } finally { Files.delete(temp); }
    }

    /** Downloads into the folder, or finishes and checks what is already there. */
    void download(File game) throws Problem, IOException {
        ready(); if (stopped) return;
        game.mkdirs(); new File(game, ".incomplete").createNewFile(); step("Getting the list of files", "");
        Map<Integer, Long> size = new ConcurrentHashMap<>(); long total = list(game, size); if (stopped) return;
        Journal.i("Steam: parts and sizes " + size);
        long need = total - Files.used(game), free = Files.free(game);
        if (need > free) throw new Problem("space", "The game needs " + Files.gb(need) + " more, and there is " + Files.gb(free) + " free here.");
        // Every pass compares the files with Steam's checksums and fetches what is missing or wrong; done when one finds nothing.
        for (int i = 0, idle = 0; !stopped; i++) {
            ready(); if (stopped) return;
            long got = pass(game, size, false, 0); Journal.i("Steam: pass " + (i + 1) + " fetched " + got + " bytes");
            if (stopped) return;
            if (got == 0) break;
            idle = got < 0 ? idle + 1 : 0; if (idle >= 8 || i > 200) throw new Problem("network", "The download keeps stopping. Check the connection and continue later; nothing is lost.");
            if (got < 0) sleep(5000);
        }
        if (stopped) return;
        File[] notes = game.listFiles((d, n) -> n.startsWith("manifest_") && n.endsWith(".txt")); if (notes != null) for (File f : notes) f.delete();
        Files.delete(new File(game, ".DepotDownloader")); new File(game, ".incomplete").delete();
        user.logOff(); stopped = true; client.disconnect();
    }

    /** One run of the downloader. Returns the bytes it fetched, 0 if everything was already right, -1 if it stalled without getting anything. */
    private long pass(File game, Map<Integer, Long> size, boolean listOnly, int onlyDepot) throws Problem {
        // Without its own notes the downloader checks files in place; with them it would copy large archives to repair them.
        new File(game, ".DepotDownloader/depot.config").delete(); skipped.clear();
        long[] last = {System.currentTimeMillis()}; Map<Integer, Long> bytes = new ConcurrentHashMap<>(); boolean[] moving = {false}, reading = {false}; long begun = System.currentTimeMillis(); Throwable[] bad = {null};
        long before = listOnly ? 0 : Files.used(game), whole = onlyDepot == 0 ? size.values().stream().mapToLong(x -> x).sum() : size.getOrDefault(onlyDepot, 0L);   // the library's own percentage is wrong for resumed files over 2 GB
        IDownloadListener ear = new IDownloadListener() {
            private void show(int depot, float p) {
                last[0] = System.currentTimeMillis();
                if (!moving[0]) { moving[0] = true; step("Downloading the game", ""); }
                long d = before; for (long b : bytes.values()) d += b; d = Math.min(d, whole); State.progress(d, whole); State.detail = Files.gb(d) + " of " + Files.gb(whole);
            }
            @Override public void onItemAdded(DownloadItem i) { }
            @Override public void onDownloadStarted(DownloadItem i) { }
            @Override public void onDownloadCompleted(DownloadItem i) { }
            @Override public void onDownloadFailed(DownloadItem i, Throwable e) { bad[0] = e; }
            @Override public void onStatusUpdate(String s) { last[0] = System.currentTimeMillis(); if (s.startsWith("Validating")) reading[0] = true; if (s.startsWith("Validating") && !moving[0]) step("Checking the files", "Large files take a few minutes"); }
            @Override public void onChunkCompleted(int depot, float p, long packed, long plain) { bytes.put(depot, plain); show(depot, p); }
            @Override public void onFileCompleted(int depot, String name, float p) { bytes.merge(depot, 1L, Math::max); show(depot, p); }
            @Override public void onDepotCompleted(int depot, long packed, long plain) { bytes.put(depot, plain); }
        };
        boolean finished = false; DepotDownloader d = downloader = new DepotDownloader(client, licenses, false, false, 32, Math.max(4, Runtime.getRuntime().availableProcessors()), 4);
        try {
            d.addListener(ear);
            d.add(new AppItem(APP, false, game.getPath(), "public", null, false, "windows", false, "64", false, "english", false, onlyDepot == 0 ? Collections.<Integer>emptyList() : Collections.singletonList(onlyDepot), Collections.<Long>emptyList(), false, listOnly)); d.finishAdding();
            while (!stopped && !finished) {
                try { d.getCompletion().get(1, TimeUnit.SECONDS); finished = true; }
                catch (TimeoutException e) { if (failure != null) throw failure; if (!moving[0] && !reading[0] && (!online && System.currentTimeMillis() - Math.max(offlineAt, last[0]) > 20000 || onlineAt > begun && System.currentTimeMillis() - Math.max(onlineAt, last[0]) > 12000)) break;   // the connection was lost: its answers never come
                    if (System.currentTimeMillis() - last[0] > (listOnly ? 60000 : moving[0] ? 120000 : 1800000)) break; }   // stalled: start over from what is there
                catch (ExecutionException e) { bad[0] = e.getCause(); break; }
                catch (InterruptedException e) { stopped = true; }
            }
        } finally { downloader = null; try { d.close(); } catch (Exception ignored) { } }
        if (stopped) return 0;
        if (bad[0] != null) {
            String m = "" + bad[0].getMessage(); Journal.w("Steam: download", bad[0]);
            if (m.contains("not available from this account")) { token.clear(); throw new Problem("owner", "This Steam account does not own Sonic Lost World. Sign in with the account that bought it."); }
        }
        skipped.retainAll(size.keySet()); boolean clean = finished && bad[0] == null && skipped.isEmpty();   // a part that was listed before may not be left out
        if (!skipped.isEmpty()) Journal.i("Steam: left out " + skipped);
        if (listOnly) return clean ? 0 : -1;
        long n = 0; for (long b : bytes.values()) n += b;
        if (n > 0) { long ms = System.currentTimeMillis() - begun; Journal.i("Steam: " + Files.gb(n) + " in " + ms / 1000 + " s, " + n / 125 / Math.max(ms, 1) + " Mbit/s"); }
        return n > 0 ? n : clean ? 0 : -1;
    }

    // ---- Steam Cloud: the calls Steam's own client makes for a game's saves (Cloud service, steammessages_cloud.steamclient.proto) ----
    private interface Call<T extends com.google.protobuf.GeneratedMessage.Builder<T>> { in.dragonbra.javasteam.types.AsyncJobSingle<in.dragonbra.javasteam.steam.handlers.steamunifiedmessages.callback.ServiceMethodResponse<T>> make(); }
    /** Opens the connection, signed in; the calls below need it. */
    CloudSave.Remote cloud() throws Problem {
        ready(); if (stopped) throw new Problem("stopped", "Stopped.");
        final in.dragonbra.javasteam.rpc.service.Cloud rpc = client.getHandler(in.dragonbra.javasteam.steam.handlers.steamunifiedmessages.SteamUnifiedMessages.class).createService(in.dragonbra.javasteam.rpc.service.Cloud.class);
        return new CloudSave.Remote() {
            private <T extends com.google.protobuf.GeneratedMessage.Builder<T>> T ask(String what, Call<T> c) throws Exception {
                in.dragonbra.javasteam.steam.handlers.steamunifiedmessages.callback.ServiceMethodResponse<T> a = c.make().toFuture().get(20, TimeUnit.SECONDS);
                if (a.getResult() != EResult.OK) throw new IOException("Steam Cloud, " + what + ": " + a.getResult()); return a.getBody();
            }
            @Override public long account() { return client.getSteamID().convertToUInt64(); }
            @Override public List<CloudSave.Item> list() throws Exception {
                CCloud_GetAppFileChangelist_Response.Builder l = ask("list", () -> rpc.getAppFileChangelist(CCloud_GetAppFileChangelist_Request.newBuilder().setAppid(APP).setSyncedChangeNumber(0).build()));
                List<CloudSave.Item> out = new ArrayList<>();
                for (CCloud_AppFileInfo f : l.getFilesList()) {
                    if (f.getPersistState() != in.dragonbra.javasteam.protobufs.steamclient.Enums.ECloudStoragePersistState.k_ECloudStoragePersistStatePersisted) continue;
                    String p = f.hasPathPrefixIndex() && f.getPathPrefixIndex() < l.getPathPrefixesCount() ? l.getPathPrefixes(f.getPathPrefixIndex()) : "";
                    if (!p.isEmpty() && !p.endsWith("/") && !p.endsWith("%")) p += "/";
                    out.add(new CloudSave.Item(p + f.getFileName(), CloudSave.hex(f.getShaFile().toByteArray()), f.getTimeStamp() * 1000, f.hasMachineNameIndex() && f.getMachineNameIndex() < l.getMachineNamesCount() ? l.getMachineNames(f.getMachineNameIndex()) : ""));
                }
                StringBuilder b = new StringBuilder("Steam Cloud: change " + l.getCurrentChangeNumber() + ", " + out.size() + " files"); for (CloudSave.Item i : out) b.append(", ").append(i.name.replaceAll("[0-9]{12,}", "[id]")).append(' ').append(i.sha, 0, 8); Journal.i(b.toString());
                return out;
            }
            @Override public byte[] get(CloudSave.Item i) throws Exception {
                CCloud_ClientFileDownload_Response.Builder d = ask("download", () -> rpc.clientFileDownload(CCloud_ClientFileDownload_Request.newBuilder().setAppid(APP).setFilename(i.name).build()));
                if (d.getEncrypted() || d.getRawFileSize() > 16 << 20) throw new IOException("Steam Cloud: a file this app can't read");
                okhttp3.Request.Builder q = new okhttp3.Request.Builder().url((d.getUseHttps() ? "https://" : "http://") + d.getUrlHost() + d.getUrlPath());
                for (CCloud_ClientFileDownload_Response.HTTPHeaders h : d.getRequestHeadersList()) q.header(h.getName(), h.getValue());
                byte[] b; try (okhttp3.Response a = http.newCall(q.build()).execute()) { if (!a.isSuccessful()) throw new IOException("Steam Cloud, download: " + a.code()); b = a.body().bytes(); }
                if (d.getFileSize() != d.getRawFileSize() && b.length > 2 && b[0] == 'P' && b[1] == 'K')   // stored packed
                    try (java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(b))) { if (z.getNextEntry() == null) throw new IOException("Steam Cloud: an empty file"); b = z.readAllBytes(); }
                return b;
            }
            @Override public void put(String name, byte[] data, long time, List<String> remove) throws Exception {
                CCloud_BeginAppUploadBatch_Request.Builder q = CCloud_BeginAppUploadBatch_Request.newBuilder().setAppid(APP).setMachineName(android.os.Build.MODEL).addAllFilesToDelete(remove); if (name != null) q.addFilesToUpload(name);
                long batch = ask("begin", () -> rpc.beginAppUploadBatch(q.build())).getBatchId(); boolean ok = false;
                try {
                    for (String x : remove) ask("remove", () -> rpc.clientDeleteFile(CCloud_ClientDeleteFile_Request.newBuilder().setAppid(APP).setFilename(x).setIsExplicitDelete(true).setUploadBatchId(batch).build()));
                    if (name != null) send(name, data, time, batch);
                    ok = true;
                } finally { boolean good = ok; try { ask("end", () -> rpc.completeAppUploadBatchBlocking(CCloud_CompleteAppUploadBatch_Request.newBuilder().setAppid(APP).setBatchId(batch).setBatchEresult((good ? EResult.OK : EResult.Fail).code()).build())); } catch (Exception e) { if (ok) throw e; } }
            }
            private void send(String name, byte[] data, long time, long batch) throws Exception {
                com.google.protobuf.ByteString sha = com.google.protobuf.ByteString.copyFrom(java.security.MessageDigest.getInstance("SHA-1").digest(data));
                in.dragonbra.javasteam.steam.handlers.steamunifiedmessages.callback.ServiceMethodResponse<CCloud_ClientBeginFileUpload_Response.Builder> a = rpc.clientBeginFileUpload(CCloud_ClientBeginFileUpload_Request.newBuilder().setAppid(APP).setFileSize(data.length).setRawFileSize(data.length)
                    .setFileSha(sha).setTimeStamp(time / 1000).setFilename(name).setPlatformsToSync(-1).setCellId(cell).setCanEncrypt(false).setIsSharedFile(false).setUploadBatchId(batch).build()).toFuture().get(20, TimeUnit.SECONDS);
                if (a.getResult() == EResult.DuplicateRequest) return;   // Steam has this very file already
                if (a.getResult() != EResult.OK) throw new IOException("Steam Cloud, upload: " + a.getResult());
                if (a.getBody().getEncryptFile()) throw new IOException("Steam Cloud wants an encrypted file");
                boolean sent = true;
                for (ClientCloudFileUploadBlockDetails b : a.getBody().getBlockRequestsList()) {
                    byte[] part = b.hasExplicitBodyData() && !b.getExplicitBodyData().isEmpty() ? b.getExplicitBodyData().toByteArray() : Arrays.copyOfRange(data, (int) b.getBlockOffset(), (int) b.getBlockOffset() + (b.getBlockLength() > 0 ? b.getBlockLength() : data.length));
                    String type = "application/octet-stream"; okhttp3.Request.Builder q = new okhttp3.Request.Builder().url((b.getUseHttps() ? "https://" : "http://") + b.getUrlHost() + b.getUrlPath());
                    for (ClientCloudFileUploadBlockDetails.HTTPHeaders h : b.getRequestHeadersList()) { if (h.getName().equalsIgnoreCase("Content-Type")) type = h.getValue(); else if (!h.getName().equalsIgnoreCase("Content-Length")) q.header(h.getName(), h.getValue()); }
                    q.method(b.getHttpMethod() == 3 ? "POST" : "PUT", okhttp3.RequestBody.create(part, okhttp3.MediaType.parse(type)));
                    try (okhttp3.Response x = http.newCall(q.build()).execute()) { if (!x.isSuccessful()) { Journal.w("Steam Cloud, upload: " + x.code(), null); sent = false; } }
                }
                boolean good = sent; CCloud_ClientCommitFileUpload_Response.Builder c = ask("commit", () -> rpc.clientCommitFileUpload(CCloud_ClientCommitFileUpload_Request.newBuilder().setTransferSucceeded(good).setAppid(APP).setFileSha(sha).setFilename(name).build()));
                if (!sent || !c.getFileCommitted()) throw new IOException("Steam Cloud did not take the save");
            }
        };
    }
    void close() { try { if (online) user.logOff(); } catch (Exception ignored) { } stop(); }
}
