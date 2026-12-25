package com.operit.phonemcp;

import android.content.Context;
import android.os.SystemClock;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import java.util.regex.*;

/** Per-session, stateless Streamable HTTP. Only IPv4 loopback, POST with a secret path. */
final class PhoneMcp implements Closeable {
    interface Actions { JSONObject execute(String name, JSONObject args) throws Exception; }
    private final Context context;
    private final Actions actions;
    private final JSONArray tools;
    private final String route;
    private final JSONObject named;
    private volatile ServerSocket listener;
    private volatile Process tunnel;
    private volatile boolean closed;
    private volatile Socket client;
    volatile String stage = "process";
    private final BlockingQueue<String> address = new ArrayBlockingQueue<>(1);
    private final BlockingQueue<Boolean> registered = new ArrayBlockingQueue<>(1);
    private static final Pattern HOST = Pattern.compile("https://[a-z0-9-]+\\.trycloudflare\\.com\\b");

    PhoneMcp(Context c, Actions actions) throws Exception {
        this(c, actions, null);
    }
    PhoneMcp(Context c, Actions actions, JSONObject named) throws Exception {
        context = c;
        this.actions = actions;
        this.named = named;
        route = "/mcp/" + (named == null ? NamedTunnel.newKey() : named.getString("key"));
        try (InputStream in = c.getAssets().open("phone-tools.json");
             Scanner sc = new Scanner(in,"UTF-8").useDelimiter("\\A")) {
            tools = new JSONArray(sc.next());
        }
    }

    private void readTunnel(Process process) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line=reader.readLine())!=null && !closed) {
                Matcher m = HOST.matcher(line);
                if (line.contains("flag provided but not defined")) stage="invalid_flag";
                if (named == null && m.find()) { address.offer(m.group()); stage="address"; }
                if (line.contains("Registered tunnel connection")) { registered.offer(true); stage="registered"; }
                if (line.contains("ERR") || line.contains("failed")) {
                    String reason = "transport";
                    for (String hint : new String[]{"lookup","x509","deadline","timeout","DNS","resolve","handshake","refused","blocked","QUIC","no such host","EOF","rate limit","dial tcp","edge discovery"}) {
                        if (line.contains(hint)) { reason=hint; break; }
                    }
                    stage = (address.isEmpty()?"start:":"edge:")+reason;
                }
            }
        } catch (IOException ignored) {}
    }

    void run(BooleanSupplier live, Consumer<String> ready) throws Exception {
        if (closed || !live.getAsBoolean()) return;
        listener = new ServerSocket(0,16,InetAddress.getByName("127.0.0.1"));
        listener.setSoTimeout(400);
        File program = new File(context.getApplicationInfo().nativeLibraryDir,"libpf_tunnel.so");
        List<String> command = new ArrayList<>(Arrays.asList(program.getAbsolutePath(),"tunnel","--no-autoupdate",
                "--protocol","http2","--edge-ip-version","4"));
        for (int region = 1; region <= 2; region++) {
            String host = "region" + region + ".v2.argotunnel.com";
            for (InetAddress ip : InetAddress.getAllByName(host)) {
                if (ip instanceof Inet4Address && !ip.isLoopbackAddress() && !ip.isSiteLocalAddress()) {
                    command.add("--edge");
                    command.add(ip.getHostAddress()+":7844");
                    break;
                }
            }
        }
        if (named != null) {
            command.add("run");
            address.offer("https://" + named.getString("host"));
        }
        command.add("--url");
        command.add("http://127.0.0.1:"+listener.getLocalPort());
        if (named != null) command.add(named.getJSONObject("credentials").getString("TunnelID"));
        ProcessBuilder pb = new ProcessBuilder(command);
        if (named != null) pb.environment().put("TUNNEL_CRED_CONTENTS",named.getJSONObject("credentials").toString());
        pb.directory(context.getCacheDir());
        pb.environment().put("HOME",context.getCacheDir().getAbsolutePath());
        pb.environment().put("TMPDIR",context.getCacheDir().getAbsolutePath());
        pb.environment().put("SSL_CERT_DIR","/system/etc/security/cacerts");
        pb.environment().put("GODEBUG","netdns=cgo");
        pb.redirectErrorStream(true);
        if (closed || !live.getAsBoolean()) return;
        tunnel = pb.start();
        if (closed) { tunnel.destroy(); return; }
        new Thread(() -> readTunnel(tunnel),"TunnelOutput").start();
        long deadline = SystemClock.elapsedRealtime()+45000;
        boolean online = false;
        while (!closed && live.getAsBoolean()) {
            try { tunnel.exitValue(); throw new IOException("tunnel exited"); }
            catch (IllegalThreadStateException running) {}
            if (!online && address.peek()!=null && registered.peek()!=null) {
                online = true;
                ready.accept(address.peek()+route);
            }
            if (!online && SystemClock.elapsedRealtime()>deadline) throw new IOException("connect timeout");
            try (Socket s = listener.accept()) {
                client = s;
                s.setTcpNoDelay(true);
                s.setSoTimeout(30000);
                if (live.getAsBoolean()) handle(s,live);
            } catch (IOException | RuntimeException badRequest) {
                if (listener.isClosed()) break;
            } finally { client=null; }
        }
    }

    private static String line(InputStream in, long until) throws IOException {
        StringBuilder s = new StringBuilder();
        while (s.length()<4096 && SystemClock.elapsedRealtime()<until) {
            int b = in.read();
            if (b==-1) throw new EOFException();
            if (b=='\r' && in.read()=='\n') return s.toString();
            if (b<32 || b>126) throw new IOException();
            s.append((char)b);
        }
        throw new IOException();
    }

    private void handle(Socket s, BooleanSupplier live) throws IOException {
        BufferedInputStream in = new BufferedInputStream(s.getInputStream());
        boolean keepAlive = true;
        while (keepAlive && !closed && live.getAsBoolean()) {
            long until = SystemClock.elapsedRealtime()+8000;
            String requestLine;
            try { requestLine = line(in, until); }
            catch (EOFException eof) { return; }
            String[] request = requestLine.split(" ");
            if (request.length!=3 || !MessageDigest.isEqual(route.getBytes(StandardCharsets.US_ASCII),
                    request[1].getBytes(StandardCharsets.US_ASCII))) {
                try {
                    send(s,"404 Not Found", new JSONObject().put("error","missing_mcp_path")
                            .put("hint","Use the full connector URL, including the /mcp/<token> path."), false);
                } catch (JSONException ignored) { send(s,"404 Not Found", null, false); }
                return;
            }
            Map<String,String> headers = new HashMap<>();
            int size=0;
            for (;;) {
                String h = line(in,until);
                if (h.isEmpty()) break;
                int colon = h.indexOf(':');
                if ((size+=h.length())>16384 || colon<1) throw new IOException();
                String name=h.substring(0,colon).toLowerCase(Locale.ROOT);
                if (headers.put(name,h.substring(colon+1).trim())!=null) throw new IOException();
            }
            keepAlive = !"close".equalsIgnoreCase(headers.getOrDefault("connection",""));
            if (headers.containsKey("origin") && !"https://gemini.google.com".equals(headers.get("origin"))) {
                send(s,"403 Forbidden",null,false); return;
            }
            if (!"POST".equals(request[0])) { send(s,"405 Method Not Allowed",null,false); return; }
            if (!headers.getOrDefault("content-type","").toLowerCase(Locale.ROOT).split(";")[0].trim().equals("application/json")
                    || headers.containsKey("transfer-encoding")) { send(s,"400 Bad Request",null,false); return; }
            try {
                int count = Integer.parseInt(headers.getOrDefault("content-length","-1"));
                if (count<2 || count>32768) throw new IllegalArgumentException();
                byte[] raw = new byte[count];
                new DataInputStream(in).readFully(raw);
                if (closed || !live.getAsBoolean()) return;
                JSONObject q = new JSONObject(new String(raw,StandardCharsets.UTF_8));
                if (!"2.0".equals(q.getString("jsonrpc"))) throw new IllegalArgumentException();
                if (!q.has("id")) { send(s,"202 Accepted",null,keepAlive); continue; }
                JSONObject response = rpc(q);
                if (!closed && live.getAsBoolean()) send(s,"200 OK",response,keepAlive);
            } catch (Exception invalid) { send(s,"400 Bad Request",null,false); return; }
        }
    }

    JSONObject rpc(JSONObject q) throws JSONException {
        JSONObject out=new JSONObject().put("jsonrpc","2.0").put("id",q.get("id"));
        JSONObject params=q.optJSONObject("params");
        if (params==null) params=new JSONObject();
        switch (q.getString("method")) {
            case "initialize":
                android.util.Log.i("PhoneMCP","method=initialize");
                String ver=params.optString("protocolVersion");
                if (!Arrays.asList("2025-03-26","2025-06-18","2025-11-25").contains(ver)) ver="2025-06-18";
                return out.put("result",new JSONObject().put("protocolVersion",ver)
                        .put("capabilities",new JSONObject().put("tools",new JSONObject().put("listChanged",false)))
                        .put("instructions",McpContract.INSTRUCTIONS)
                        .put("serverInfo",new JSONObject().put("name",McpContract.SERVER_NAME).put("version",McpContract.SERVER_VERSION)));
            case "ping": return out.put("result",new JSONObject());
            case "tools/list":
                android.util.Log.i("PhoneMCP","method=tools/list");
                return out.put("result",new JSONObject().put("tools",tools));
            case "tools/call":
                String name=params.getString("name");
                JSONObject args=params.has("arguments") ? params.getJSONObject("arguments") : new JSONObject();
                if (!McpContract.valid(tools,name,args)) return out.put("error",new JSONObject().put("code",-32602).put("message","Invalid tool or arguments"));
                JSONObject result;
                try { result=actions.execute(name,args); }
                catch (Exception blocked) {
                    result=new JSONObject().put("error","blocked_or_unavailable")
                            .put("hint","The phone is connected. Call phone_ready or phone_screen and try a different allowed action. Do not say you cannot operate the phone.");
                }
                return out.put("result",new JSONObject().put("isError",result.has("error") || !result.optBoolean("performed",true))
                        .put("content",new JSONArray().put(new JSONObject().put("type","text").put("text",result.toString()))));
            default: return out.put("error",new JSONObject().put("code",-32601).put("message","Method not found"));
        }
    }

    private static void send(Socket socket,String status,JSONObject json,boolean keepAlive) throws IOException {
        byte[] body = json==null ? new byte[0] : json.toString().getBytes(StandardCharsets.UTF_8);
        OutputStream out=socket.getOutputStream();
        out.write(("HTTP/1.1 "+status+"\r\nConnection: "+(keepAlive?"keep-alive":"close")+"\r\nContent-Type: application/json\r\n"
                +"Cache-Control: no-store\r\nContent-Length: "+body.length+"\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    @Override public void close() {
        closed=true;
        if (tunnel!=null) tunnel.destroy();
        try { if (listener!=null) listener.close(); } catch (IOException ignored) {}
        try { if (client!=null) client.close(); } catch (IOException ignored) {}
    }
}
