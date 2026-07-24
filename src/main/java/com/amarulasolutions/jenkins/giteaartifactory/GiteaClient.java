/*
 * Copyright 2026 Amarula Solutions
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.amarulasolutions.jenkins.giteaartifactory;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.BufferedSink;
import okio.Okio;
import okio.Source;

import java.io.IOException;
import java.io.InputStream;
import java.security.KeyManagementException;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * HTTP client wrapper for Gitea Generic Package Registry REST API calls.
 * <p>
 * Uses OkHttp 4.x for all HTTP operations, with token-based authentication
 * and streaming request bodies for artifact uploads.
 * <p>
 * All Gitea Generic Package API endpoints follow the pattern:
 * <pre>
 * /api/packages/{owner}/generic/{package_name}/{package_version}[/{filename}]
 * </pre>
 */
public final class GiteaClient {

    private static final Logger LOGGER = Logger.getLogger(GiteaClient.class.getName());

    private static final MediaType APPLICATION_OCTET_STREAM =
            MediaType.parse("application/octet-stream");

    private static volatile OkHttpClient CLIENT = buildDefaultClient();

    private GiteaClient() {
        // utility class — no instantiation
    }

    // ---- configuration ----------------------------------------------------

    /**
     * (Re)configures the HTTP client for the given SSL trust mode.
     * <p>
     * Call this before any API operation to ensure the client matches
     * the user's "Trust self-signed certificates" setting.
     *
     * @param trustSelfSigned if {@code true}, all TLS certificates are
     *                        accepted (including self-signed and expired)
     */
    public static void configure(boolean trustSelfSigned) {
        if (trustSelfSigned) {
            CLIENT = buildTrustAllClient();
            LOGGER.info("GiteaClient configured to trust all SSL certificates");
        } else {
            CLIENT = buildDefaultClient();
        }
    }

    private static OkHttpClient buildDefaultClient() {
        return new OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
                .followRedirects(true)
                .build();
    }

    private static OkHttpClient buildTrustAllClient() {
        TrustManager[] trustAll = new TrustManager[]{
                new X509TrustManager() {
                    @Override
                    public void checkClientTrusted(X509Certificate[] chain,
                                                   String authType) {
                    }

                    @Override
                    public void checkServerTrusted(X509Certificate[] chain,
                                                   String authType) {
                    }

                    @Override
                    public X509Certificate[] getAcceptedIssuers() {
                        return new X509Certificate[0];
                    }
                }
        };

        try {
            SSLContext sslContext = SSLContext.getInstance("TLS");
            sslContext.init(null, trustAll, new SecureRandom());
            SSLSocketFactory sslSocketFactory = sslContext.getSocketFactory();

            return new OkHttpClient.Builder()
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(60, TimeUnit.SECONDS)
                    .writeTimeout(60, TimeUnit.SECONDS)
                    .followRedirects(true)
                    .sslSocketFactory(sslSocketFactory,
                            (X509TrustManager) trustAll[0])
                    .hostnameVerifier((hostname, session) -> true)
                    .build();
        } catch (NoSuchAlgorithmException | KeyManagementException e) {
            LOGGER.log(Level.SEVERE,
                    "Failed to create trust-all SSL context, falling back to defaults", e);
            return buildDefaultClient();
        }
    }

    // ---- public API -----------------------------------------------------

    /**
     * Sanitizes a Jenkins job name into a valid Gitea package name.
     * <p>
     * Gitea generic package names must match {@code ^[a-zA-Z0-9._-]+$}.
     * Any character outside this set is replaced with a hyphen.
     *
     * @param name the Jenkins job name (may contain spaces, etc.)
     * @return a sanitized package name safe for Gitea API URLs
     */
    public static String sanitizePackageName(String name) {
        if (name == null || name.isEmpty()) {
            return "unnamed";
        }
        return name.replaceAll("[^a-zA-Z0-9._-]", "-");
    }

    /**
     * Uploads a file to the Gitea Generic Package Registry.
     *
     * @param serverUrl    base URL of the Gitea instance
     * @param owner        Gitea user or organization
     * @param packageName  name of the generic package (Jenkins job name)
     * @param version      package version (Jenkins build number)
     * @param filePath     relative path of the file within the package
     * @param token        Gitea personal access token
     * @param inputStream  the file content to upload
     * @param contentLength the total size of the content in bytes
     * @throws IOException on network or HTTP error
     */
    public static void upload(String serverUrl, String owner, String packageName,
                              String version, String filePath, String token,
                              InputStream inputStream, long contentLength)
            throws IOException {

        String url = buildUrl(serverUrl, owner, packageName, version, filePath);

        RequestBody body = new RequestBody() {
            @Override
            public MediaType contentType() {
                return APPLICATION_OCTET_STREAM;
            }

            @Override
            public void writeTo(BufferedSink sink) throws IOException {
                try (Source source = Okio.source(inputStream)) {
                    sink.writeAll(source);
                }
            }
        };

        Request request = new Request.Builder()
                .url(url)
                .put(body)
                .header("Authorization", "token " + token)
                .header("Accept", "application/json")
                .build();

        LOGGER.fine("PUT " + url);
        try (Response response = CLIENT.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                okhttp3.ResponseBody respBody = response.body();
                String responseBody = respBody != null ? respBody.string() : "(no body)";
                throw new IOException("PUT " + url + " failed: HTTP "
                        + response.code() + " — " + responseBody);
            }
        }
    }

    /**
     * Downloads a file from the Gitea Generic Package Registry.
     *
     * @return an {@link InputStream} containing the file content
     * @throws IOException on network or HTTP error
     */
    public static InputStream download(String serverUrl, String owner,
                                       String packageName, String version,
                                       String filePath, String token)
            throws IOException {

        String url = buildUrl(serverUrl, owner, packageName, version, filePath);

        Request request = new Request.Builder()
                .url(url)
                .get()
                .header("Authorization", "token " + token)
                .header("Accept", "application/octet-stream")
                .build();

        LOGGER.fine("GET " + url);
        Response response = CLIENT.newCall(request).execute();
        if (!response.isSuccessful()) {
            okhttp3.ResponseBody respBody = response.body();
            String responseBody = respBody != null ? respBody.string() : "(no body)";
            response.close();
            throw new IOException("GET " + url + " failed: HTTP "
                    + response.code() + " — " + responseBody);
        }
        // Response will be closed by the caller when they close the returned InputStream
        okhttp3.ResponseBody respBody = response.body();
        if (respBody == null) {
            response.close();
            throw new IOException("GET " + url + " returned empty body");
        }
        return respBody.byteStream();
    }

    /**
     * Checks whether a file exists via an HTTP HEAD request.
     *
     * @return {@code true} if the file exists (HTTP 200)
     */
    public static boolean exists(String serverUrl, String owner,
                                 String packageName, String version,
                                 String filePath, String token)
            throws IOException {

        String url = buildUrl(serverUrl, owner, packageName, version, filePath);

        Request request = new Request.Builder()
                .url(url)
                .head()
                .header("Authorization", "token " + token)
                .build();

        LOGGER.fine("HEAD " + url);
        try (Response response = CLIENT.newCall(request).execute()) {
            return response.isSuccessful();
        }
    }

    /**
     * Returns the content length of a file via an HTTP HEAD request.
     *
     * @return the value of the {@code Content-Length} header
     * @throws IOException if the file does not exist or the request fails
     */
    public static long contentLength(String serverUrl, String owner,
                                     String packageName, String version,
                                     String filePath, String token)
            throws IOException {

        String url = buildUrl(serverUrl, owner, packageName, version, filePath);

        Request request = new Request.Builder()
                .url(url)
                .head()
                .header("Authorization", "token " + token)
                .build();

        LOGGER.fine("HEAD " + url);
        try (Response response = CLIENT.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new IOException("HEAD " + url + " failed: HTTP "
                        + response.code());
            }
            String contentLength = response.header("Content-Length");
            if (contentLength != null) {
                return Long.parseLong(contentLength);
            }
            return 0L;
        }
    }

    /**
     * Deletes an entire package version from the Gitea Generic Package Registry.
     *
     * @return {@code true} if the delete was successful (HTTP 204)
     */
    public static boolean deletePackageVersion(String serverUrl, String owner,
                                               String packageName, String version,
                                               String token)
            throws IOException {

        String url = buildBaseUrl(serverUrl, owner, packageName, version);

        Request request = new Request.Builder()
                .url(url)
                .delete()
                .header("Authorization", "token " + token)
                .build();

        LOGGER.fine("DELETE " + url);
        try (Response response = CLIENT.newCall(request).execute()) {
            // Gitea returns 204 No Content on successful delete
            return response.code() == 204 || response.code() == 200;
        }
    }

    /**
     * Lists the files in a package version.
     * <p>
     * Uses the Gitea API which returns a JSON array of package file objects.
     *
     * @return a list of file paths within this package version
     */
    public static List<String> listFiles(String serverUrl, String owner,
                                         String packageName, String version,
                                         String token)
            throws IOException {

        String url = buildFilesUrl(serverUrl, owner, packageName, version);

        Request request = new Request.Builder()
                .url(url)
                .get()
                .header("Authorization", "token " + token)
                .header("Accept", "application/json")
                .build();

        LOGGER.fine("GET " + url);
        try (Response response = CLIENT.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                okhttp3.ResponseBody respBody = response.body();
                String body = respBody != null ? respBody.string() : "(no body)";
                LOGGER.warning("listFiles failed: HTTP " + response.code()
                        + " — " + body);
                return Collections.emptyList();
            }

            okhttp3.ResponseBody responseBody = response.body();
            String body = responseBody != null ? responseBody.string() : "[]";

            LOGGER.fine("listFiles response: " + body);

            // Parse the response — Gitea returns a JSON array of package file objects
            List<String> files = parseFileList(body);
            if (files.isEmpty() && !body.equals("[]")) {
                LOGGER.warning("listFiles: could not extract file names from response: "
                        + (body.length() > 500 ? body.substring(0, 500) + "..." : body));
            }
            return files;
        }
    }

    /**
     * Tests connectivity to a Gitea instance by verifying that the server is
     * reachable, the owner exists, and the token has package read permissions.
     *
     * <p>Uses {@code GET /api/v1/packages/{owner}} — a successful response
     * (200) confirms the connection is valid. The returned string is a
     * human-readable success message.
     *
     * @param serverUrl base URL of the Gitea instance
     * @param owner     Gitea user or organization
     * @param token     Gitea personal access token
     * @return a success message with the package count
     * @throws IOException with a descriptive message on any failure
     */
    public static String testConnection(String serverUrl, String owner, String token)
            throws IOException {

        String url = buildPackagesUrl(serverUrl, owner);

        Request request = new Request.Builder()
                .url(url)
                .get()
                .header("Authorization", "token " + token)
                .header("Accept", "application/json")
                .build();

        LOGGER.fine("GET " + url);
        try (Response response = CLIENT.newCall(request).execute()) {
            if (response.code() == 401 || response.code() == 403) {
                throw new IOException(
                        "Authentication failed (HTTP " + response.code()
                        + "). Check your API token permissions.");
            }
            if (response.code() == 404) {
                throw new IOException(
                        "Owner '" + owner + "' not found (HTTP 404). "
                        + "Verify the owner name and that the token has access.");
            }
            if (!response.isSuccessful()) {
                okhttp3.ResponseBody respBody = response.body();
                String body = respBody != null ? respBody.string() : "";
                throw new IOException(
                        "HTTP " + response.code() + " — " + body);
            }

            okhttp3.ResponseBody respBody = response.body();
            String body = respBody != null ? respBody.string() : "[]";
            int count = parseFileList(body).size();

            return "Connected successfully to " + serverUrl
                    + " (owner '" + owner + "' has " + count + " package"
                    + (count == 1 ? "" : "s") + ")";
        }
    }

    // ---- internal helpers -----------------------------------------------

    /**
     * Builds the full URL for a specific file in a package version.
     * <pre>/api/packages/{owner}/generic/{package_name}/{package_version}/{filename}</pre>
     */
    private static String buildUrl(String serverUrl, String owner,
                                   String packageName, String version,
                                   String filePath) {
        return buildBaseUrl(serverUrl, owner, packageName, version)
                + "/" + urlEncode(filePath);
    }

    /**
     * Builds the base URL for a package version.
     * <pre>/api/packages/{owner}/generic/{package_name}/{package_version}</pre>
     */
    private static String buildBaseUrl(String serverUrl, String owner,
                                       String packageName, String version) {
        return buildServerBase(serverUrl) + "/api/packages/"
                + urlEncode(owner) + "/generic/"
                + urlEncode(packageName) + "/"
                + urlEncode(version);
    }

    /**
     * Builds the URL for listing packages owned by an owner.
     * <pre>/api/v1/packages/{owner}</pre>
     */
    private static String buildPackagesUrl(String serverUrl, String owner) {
        return buildServerBase(serverUrl) + "/api/v1/packages/"
                + urlEncode(owner);
    }

    /**
     * Builds the URL for listing files in a package version.
     * <pre>/api/v1/packages/{owner}/generic/{name}/{version}/files</pre>
     */
    private static String buildFilesUrl(String serverUrl, String owner,
                                        String packageName, String version) {
        return buildServerBase(serverUrl) + "/api/v1/packages/"
                + urlEncode(owner) + "/generic/"
                + urlEncode(packageName) + "/"
                + urlEncode(version) + "/files";
    }

    /**
     * Strips the trailing slash from the server URL.
     */
    private static String buildServerBase(String serverUrl) {
        return serverUrl.endsWith("/")
                ? serverUrl.substring(0, serverUrl.length() - 1)
                : serverUrl;
    }

    /**
     * Minimal URL encoding for path segments.
     */
    private static String urlEncode(String value) {
        return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8)
                .replace("+", "%20");
    }

    /**
     * Parses a Gitea API JSON array response to extract file names.
     * <p>
     * Gitea returns objects with a {@code name} field. We extract these
     * using simple string operations rather than a full JSON parser, since
     * the response format is well-defined.
     */
    private static List<String> parseFileList(String jsonBody) {
        List<String> files = new ArrayList<>();
        // Simple extraction of "name":"..." or "Name":"..." values
        String search = "\"name\"";
        int idx = 0;
        while ((idx = jsonBody.indexOf(search, idx)) >= 0) {
            int colon = jsonBody.indexOf(':', idx);
            if (colon < 0) break;
            int startQuote = jsonBody.indexOf('"', colon + 1);
            if (startQuote < 0) break;
            int endQuote = jsonBody.indexOf('"', startQuote + 1);
            if (endQuote < 0) break;
            String fileName = jsonBody.substring(startQuote + 1, endQuote);
            if (!fileName.isEmpty()) {
                files.add(fileName);
            }
            idx = endQuote + 1;
        }
        // Also check for "Name" (capitalized)
        search = "\"Name\"";
        idx = 0;
        while ((idx = jsonBody.indexOf(search, idx)) >= 0) {
            int colon = jsonBody.indexOf(':', idx);
            if (colon < 0) break;
            int startQuote = jsonBody.indexOf('"', colon + 1);
            if (startQuote < 0) break;
            int endQuote = jsonBody.indexOf('"', startQuote + 1);
            if (endQuote < 0) break;
            String fileName = jsonBody.substring(startQuote + 1, endQuote);
            if (!fileName.isEmpty() && !files.contains(fileName)) {
                files.add(fileName);
            }
            idx = endQuote + 1;
        }
        return files;
    }
}
