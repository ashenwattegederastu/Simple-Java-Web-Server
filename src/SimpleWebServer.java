import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

public class SimpleWebServer {
    private static final int PORT = 8080;
    private static final String UPLOAD_DIR = "uploads";
    private static final String WEB_ROOT = ".";
    // Executor for concurrent client handling
    private static final ExecutorService threadPool = Executors.newCachedThreadPool();

    public static void main(String[] args) {
        System.out.println("Starting SimpleWebServer on port " + PORT + "...");

        // Ensure upload directory exists
        File uploadDir = new File(UPLOAD_DIR);
        if (!uploadDir.exists()) {
            if (uploadDir.mkdir()) {
                System.out.println("Created upload directory: " + uploadDir.getAbsolutePath());
            }
        }

        try (ServerSocket serverSocket = new ServerSocket(PORT)) {
            System.out.println("Server started. Listening for connections...");

            while (true) {
                try {
                    Socket clientSocket = serverSocket.accept();
                    threadPool.submit(new ClientHandler(clientSocket));
                } catch (IOException e) {
                    System.err.println("Accept failed: " + e.getMessage());
                }
            }
        } catch (IOException e) {
            System.err.println("Could not start server on port " + PORT);
            e.printStackTrace();
        }
    }

    private static class ClientHandler implements Runnable {
        private final Socket socket;

        public ClientHandler(Socket socket) {
            this.socket = socket;
        }

        @Override
        public void run() {
            try (InputStream in = socket.getInputStream();
                    OutputStream out = socket.getOutputStream()) {

                // We need to read the headers first to parse the request
                HttpRequest request = parseRequest(in);
                if (request == null)
                    return; // Invalid request or connection closed

                System.out.println("[" + new Date() + "] " + request.method + " " + request.path);

                handleRequest(request, in, out);

            } catch (Exception e) {
                System.err.println("Error handling client: " + e.getMessage());
                e.printStackTrace();
            } finally {
                try {
                    socket.close();
                } catch (IOException e) {
                    // ignore
                }
            }
        }

        private void handleRequest(HttpRequest request, InputStream in, OutputStream out) throws IOException {
            if (request.method.equals("GET")) {
                handleGet(request, out);
            } else if (request.method.equals("POST") && request.path.equals("/upload")) {
                handleFileUpload(request, in, out);
            } else {
                sendResponse(out, 405, "Method Not Allowed", "text/plain", "Method not allowed.");
            }
        }

        private void handleGet(HttpRequest request, OutputStream out) throws IOException {
            String path = request.path;

            // Default to index.html
            if (path.equals("/")) {
                path = "/index.html";
            }

            // Special case: List uploads
            if (path.equals("/uploads") || path.equals("/uploads/")) {
                sendUploadsList(out);
                return;
            }

            File file = new File(WEB_ROOT, path);

            // Security: Prevent accessing files outside root
            if (!file.getCanonicalPath().startsWith(new File(WEB_ROOT).getCanonicalPath())) {
                sendResponse(out, 403, "Forbidden", "text/plain", "Access Denied");
                return;
            }

            if (file.exists() && !file.isDirectory()) {
                String contentType = estimateContentType(file.getName());
                sendFile(out, file, contentType);
            } else {
                sendResponse(out, 404, "Not Found", "text/plain", "404 Not Found: " + path);
            }
        }

        private void handleFileUpload(HttpRequest request, InputStream in, OutputStream out) throws IOException {
            String contentType = request.headers.get("content-type");
            if (contentType == null || !contentType.contains("multipart/form-data")) {
                sendResponse(out, 400, "Bad Request", "text/plain", "Content-Type must be multipart/form-data");
                return;
            }

            // Extract boundary
            String boundary = null;
            for (String part : contentType.split(";")) {
                if (part.trim().startsWith("boundary=")) {
                    boundary = part.trim().substring("boundary=".length());
                    // Remove quotes if present
                    if (boundary.startsWith("\"") && boundary.endsWith("\"")) {
                        boundary = boundary.substring(1, boundary.length() - 1);
                    }
                    break;
                }
            }

            if (boundary == null) {
                sendResponse(out, 400, "Bad Request", "text/plain", "Missing boundary in Content-Type");
                return;
            }

            // Parse the body
            String boundaryBytesStr = "--" + boundary;
            byte[] boundaryBytes = boundaryBytesStr.getBytes(StandardCharsets.ISO_8859_1);

            try {
                boolean fileFound = false;

                // Read until first boundary
                if (!readUntil(in, boundaryBytes)) {
                    sendResponse(out, 400, "Bad Request", "text/plain", "No boundary found");
                    return;
                }

                // Now we are after the first boundary. Loop through parts.
                while (true) {
                    // The readUntil stops after "boundary".
                    // Next should be \r\n (for next part) or --\r\n (end).

                    int b1 = in.read();
                    int b2 = in.read();

                    if (b1 == '-' && b2 == '-') {
                        break; // End of stream
                    }

                    // We expect \r\n here for a new part headers
                    if (b1 != '\r' || b2 != '\n') {
                        // lenient check or drain until \n
                    }

                    // Read Headers of this part
                    Map<String, String> partHeaders = new HashMap<>();
                    String line;
                    while ((line = readLine(in)) != null && !line.isEmpty()) {
                        int colon = line.indexOf(":");
                        if (colon > 0) {
                            String key = line.substring(0, colon).trim().toLowerCase();
                            String value = line.substring(colon + 1).trim();
                            partHeaders.put(key, value);
                        }
                    }

                    // Check Content-Disposition
                    String disposition = partHeaders.get("content-disposition");
                    if (disposition != null && disposition.contains("filename=")) {
                        // This is the file!
                        String filename = extractFilename(disposition);
                        if (filename != null && !filename.isEmpty()) {
                            // Security: sanitize filename
                            filename = Paths.get(filename).getFileName().toString();

                            // Save file
                            saveFile(in, filename, boundary);
                            fileFound = true;
                        } else {
                            // Empty filename (no file selected)
                            readUntil(in, boundaryBytes);
                        }
                    } else {
                        // Not the file we want, or a form field. Skip it.
                        readUntil(in, boundaryBytes);
                    }

                    if (fileFound)
                        break; // We only support one file for now
                }

                if (fileFound) {
                    sendResponse(out, 303, "See Other", "text/plain", "Upload successful");
                    // Note: Header Location: / is missing in standard sendResponse, so browser
                    // might not redirect properly with 303.
                    // But our sendResponse is basic.
                    // Let's manually write the response for redirect to ensure it works.
                    // Actually, let's just use what we have. 303 without Location is technically
                    // invalid.
                    // I will override sendResponse call for success.
                } else {
                    sendResponse(out, 400, "Bad Request", "text/plain", "No file uploaded");
                }

            } catch (Exception e) {
                e.printStackTrace();
                sendResponse(out, 500, "Internal Error", "text/plain", e.getMessage());
            }
        }

        private String extractFilename(String contentDisposition) {
            for (String part : contentDisposition.split(";")) {
                if (part.trim().startsWith("filename=")) {
                    String filename = part.trim().substring("filename=".length());
                    if (filename.startsWith("\"") && filename.endsWith("\"")) {
                        filename = filename.substring(1, filename.length() - 1);
                    }
                    return filename;
                }
            }
            return null;
        }

        private void saveFile(InputStream in, String filename, String boundary) throws IOException {
            File file = new File(UPLOAD_DIR, filename);
            if (file.exists()) {
                String name = file.getName();
                String ext = "";
                int dot = name.lastIndexOf(".");
                if (dot > 0) {
                    ext = name.substring(dot);
                    name = name.substring(0, dot);
                }
                long timestamp = System.currentTimeMillis();
                file = new File(UPLOAD_DIR, name + "_" + timestamp + ext);
            }

            System.out.println("Saving uploads to: " + file.getAbsolutePath());

            // The boundary in the body is preceded by \r\n
            byte[] boundaryBytes = ("\r\n--" + boundary).getBytes(StandardCharsets.ISO_8859_1);

            try (FileOutputStream fos = new FileOutputStream(file)) {
                int bufferSize = 8192;
                byte[] buffer = new byte[bufferSize];
                int bytesRead;

                byte[] tail = new byte[0];

                while ((bytesRead = in.read(buffer)) != -1) {
                    byte[] data = new byte[tail.length + bytesRead];
                    System.arraycopy(tail, 0, data, 0, tail.length);
                    System.arraycopy(buffer, 0, data, tail.length, bytesRead);

                    int boundaryIndex = indexOf(data, boundaryBytes);

                    if (boundaryIndex >= 0) {
                        fos.write(data, 0, boundaryIndex);
                        break;
                    } else {
                        int tailLen = boundaryBytes.length - 1;
                        if (data.length > tailLen) {
                            fos.write(data, 0, data.length - tailLen);
                            tail = new byte[tailLen];
                            System.arraycopy(data, data.length - tailLen, tail, 0, tailLen);
                        } else {
                            tail = data;
                        }
                    }
                }
            }
        }

        private int indexOf(byte[] data, byte[] pattern) {
            for (int i = 0; i <= data.length - pattern.length; i++) {
                boolean found = true;
                for (int j = 0; j < pattern.length; j++) {
                    if (data[i + j] != pattern[j]) {
                        found = false;
                        break;
                    }
                }
                if (found)
                    return i;
            }
            return -1;
        }

        private boolean readUntil(InputStream in, byte[] boundary) throws IOException {
            int matchIndex = 0;
            while (true) {
                int b = in.read();
                if (b == -1)
                    return false;

                if (b == (boundary[matchIndex] & 0xFF)) {
                    matchIndex++;
                    if (matchIndex == boundary.length)
                        return true;
                } else {
                    matchIndex = 0;
                    if (b == (boundary[0] & 0xFF))
                        matchIndex = 1;
                }
            }
        }

        private void sendUploadsList(OutputStream out) throws IOException {
            File dir = new File(UPLOAD_DIR);
            StringBuilder html = new StringBuilder();
            html.append("<ul>");
            if (dir.exists() && dir.isDirectory()) {
                File[] files = dir.listFiles();
                if (files != null) {
                    for (File f : files) {
                        if (!f.isDirectory()) {
                            html.append("<li>")
                                    .append("<a href=\"/uploads/").append(f.getName()).append("\" target=\"_blank\">")
                                    .append(f.getName())
                                    .append("</a>")
                                    .append(" <span style='color:var(--text-secondary)'>(").append(f.length() / 1024)
                                    .append(" KB)</span>")
                                    .append("</li>");
                        }
                    }
                }
            }
            html.append("</ul>");
            sendResponse(out, 200, "OK", "text/html", html.toString());
        }

        private void sendFile(OutputStream out, File file, String contentType) throws IOException {
            byte[] body = Files.readAllBytes(file.toPath());
            sendResponseBytes(out, 200, "OK", contentType, body);
        }

        private void sendResponse(OutputStream out, int statusCode, String statusText, String contentType,
                String content) throws IOException {
            sendResponseBytes(out, statusCode, statusText, contentType, content.getBytes(StandardCharsets.UTF_8));
        }

        private void sendResponseBytes(OutputStream out, int statusCode, String statusText, String contentType,
                byte[] content) throws IOException {
            PrintWriter writer = new PrintWriter(out, false);
            writer.printf("HTTP/1.1 %d %s\r\n", statusCode, statusText);
            writer.printf("Content-Type: %s\r\n", contentType);
            writer.printf("Content-Length: %d\r\n", content.length);

            // Add Location header if 303
            if (statusCode == 303) {
                writer.printf("Location: /\r\n");
            }

            writer.printf("Connection: close\r\n");
            writer.print("\r\n");
            writer.flush();

            out.write(content);
            out.flush();
        }

        private HttpRequest parseRequest(InputStream in) throws IOException {
            String line = readLine(in);
            if (line == null || line.isEmpty())
                return null;

            String[] parts = line.split(" ");
            if (parts.length < 2)
                return null;

            HttpRequest req = new HttpRequest();
            req.method = parts[0];
            req.path = parts[1];

            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int colon = line.indexOf(":");
                if (colon > 0) {
                    String key = line.substring(0, colon).trim();
                    String value = line.substring(colon + 1).trim();
                    req.headers.put(key.toLowerCase(), value);
                }
            }

            return req;
        }

        private String readLine(InputStream in) throws IOException {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            int b;
            while ((b = in.read()) != -1) {
                if (b == '\n') {
                    break;
                }
                buffer.write(b);
            }
            if (b == -1 && buffer.size() == 0)
                return null;

            String line = buffer.toString("UTF-8");
            if (line.endsWith("\r")) {
                line = line.substring(0, line.length() - 1);
            }
            return line;
        }

        private String estimateContentType(String filename) {
            String lower = filename.toLowerCase();
            if (lower.endsWith(".html"))
                return "text/html";
            if (lower.endsWith(".css"))
                return "text/css";
            if (lower.endsWith(".js"))
                return "application/javascript";
            if (lower.endsWith(".png"))
                return "image/png";
            if (lower.endsWith(".jpg") || lower.endsWith(".jpeg"))
                return "image/jpeg";
            if (lower.endsWith(".txt"))
                return "text/plain";
            return "application/octet-stream";
        }
    }

    private static class HttpRequest {
        String method;
        String path;
        Map<String, String> headers = new HashMap<>();
    }
}
