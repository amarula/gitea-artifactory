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

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import com.cloudbees.plugins.credentials.CredentialsMatchers;
import com.cloudbees.plugins.credentials.CredentialsProvider;
import hudson.model.Run;
import jenkins.model.Jenkins;
import jenkins.util.VirtualFile;
import org.jenkinsci.plugins.plaincredentials.StringCredentials;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Virtualized file-system representation of a remote artifact stored in
 * the Gitea Generic Package Registry.
 * <p>
 * Translates Jenkins file-reading methods ({@code open()}, {@code length()},
 * {@code exists()}) into Gitea REST API calls, allowing the Jenkins UI and
 * {@code unstash} pipeline steps to access artifacts without downloading
 * them locally until requested.
 */
@SuppressFBWarnings(value = "SE_TRANSIENT_FIELD_NOT_RESTORED",
        justification = "Build reference is restored from derived fields; config is restored by XStream")
public class GiteaVirtualFile extends VirtualFile {

    private static final long serialVersionUID = 1L;
    private static final Logger LOGGER = Logger.getLogger(GiteaVirtualFile.class.getName());

    private final GiteaArtifactManagerFactory config;
    private final transient Run<?, ?> build;
    private final String path;
    private final String jobName;
    private final String buildNumber;
    private final Set<String> allFiles;

    /**
     * Creates a virtual file representing a path within a build's artifacts.
     *
     * @param config   the global Gitea plugin configuration
     * @param build    the Jenkins build
     * @param path     the relative path to this file/directory (empty string for root)
     * @param allFiles the complete set of archived file paths in this build
     */
    public GiteaVirtualFile(GiteaArtifactManagerFactory config, Run<?, ?> build,
                            String path, Set<String> allFiles) {
        this.config = config;
        this.build = build;
        this.path = normalizePath(path);
        this.jobName = build != null ? build.getParent().getName() : null;
        this.buildNumber = build != null ? Integer.toString(build.getNumber()) : null;
        this.allFiles = allFiles != null ? allFiles : Collections.emptySet();
    }

    // ---- path helpers ---------------------------------------------------

    private static String normalizePath(String p) {
        if (p == null || p.isEmpty()) {
            return "";
        }
        String normalized = p.replace('\\', '/');
        // Remove leading slash for relative paths
        if (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        return normalized;
    }

    private String childPath(String name) {
        if (path.isEmpty()) {
            return name;
        }
        return path + "/" + name;
    }

    // ---- VirtualFile API ------------------------------------------------

    /**
     * Resolves the sanitized Gitea package name from the Jenkins job name.
     */
    private String resolvePackageName() {
        return GiteaClient.sanitizePackageName(jobName);
    }

    /**
     * Returns the build number as a String.
     */
    private String packageVersion() {
        if (build != null) {
            return Integer.toString(build.getNumber());
        }
        return buildNumber != null ? buildNumber : "0";
    }

    @Override
    public String getName() {
        if (path.isEmpty()) {
            return "";
        }
        int lastSlash = path.lastIndexOf('/');
        if (lastSlash >= 0) {
            return path.substring(lastSlash + 1);
        }
        return path;
    }

    @Override
    public URI toURI() {
        try {
            return new URI("gitea-artifactory", resolvePackageName(),
                    "/" + packageVersion() + "/" + path, null);
        } catch (URISyntaxException e) {
            return URI.create("gitea-artifactory://" + resolvePackageName()
                    + "/" + packageVersion() + "/" + path);
        }
    }

    @Override
    public VirtualFile getParent() {
        if (path.isEmpty()) {
            return this;
        }
        int lastSlash = path.lastIndexOf('/');
        if (lastSlash < 0) {
            return new GiteaVirtualFile(config, build, "", allFiles);
        }
        return new GiteaVirtualFile(config, build, path.substring(0, lastSlash), allFiles);
    }

    @Override
    public VirtualFile child(String name) {
        return new GiteaVirtualFile(config, build, childPath(name), allFiles);
    }

    @Override
    public boolean isDirectory() throws IOException {
        if (path.isEmpty()) {
            return true;
        }
        // For the Gitea generic package API, directories are implicit:
        // any path that doesn't exist as a file may be a directory prefix
        try {
            existsAsFile();
            // A file exists with this exact path → not a directory
            return false;
        } catch (IOException e) {
            // File doesn't exist → could be a directory prefix
            return true;
        }
    }

    @Override
    public boolean isFile() throws IOException {
        if (path.isEmpty()) {
            return false;
        }
        try {
            existsAsFile();
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    @Override
    public boolean exists() throws IOException {
        if (path.isEmpty()) {
            return true; // root always exists
        }
        try {
            existsAsFile();
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    @Override
    public long length() throws IOException {
        String token = resolveToken();
        if (token == null) {
            throw new IOException("No API token configured");
        }
        String packageName = resolvePackageName();
        String packageVersion = packageVersion();

        return GiteaClient.contentLength(
                config.getServerUrl(),
                config.getOwner(),
                packageName,
                packageVersion,
                path,
                token
        );
    }

    @Override
    public long lastModified() throws IOException {
        // Gitea generic packages don't expose per-file last-modified timestamps
        return 0L;
    }

    @Override
    public boolean canRead() throws IOException {
        return exists();
    }

    @Override
    public InputStream open() throws IOException {
        String token = resolveToken();
        if (token == null) {
            throw new IOException("No API token configured");
        }
        String packageName = resolvePackageName();
        String packageVersion = packageVersion();

        LOGGER.fine("Downloading artifact: " + packageName + "/"
                + packageVersion + "/" + path);

        return GiteaClient.download(
                config.getServerUrl(),
                config.getOwner(),
                packageName,
                packageVersion,
                path,
                token
        );
    }

    @Override
    public VirtualFile[] list() throws IOException {
        String token = resolveToken();
        String packageName = resolvePackageName();
        String packageVersion = packageVersion();

        // Try the Gitea API first — GET /api/v1/packages/{owner}/generic/{name}/{version}/files
        List<String> files = Collections.emptyList();
        if (token != null && config != null) {
            try {
                files = GiteaClient.listFiles(
                        config.getServerUrl(),
                        config.getOwner(),
                        packageName,
                        packageVersion,
                        token
                );
            } catch (IOException e) {
                LOGGER.warning("Failed to list files via Gitea API: " + e.getMessage());
            }
        }

        // Fall back to locally tracked files if the API returned nothing
        if (files.isEmpty() && !allFiles.isEmpty()) {
            LOGGER.fine("Using locally tracked file list");
            files = new ArrayList<>(allFiles);
        }

        // Filter to direct children of this directory
        List<String> entryNames = new ArrayList<>();
        for (String f : files) {
            String normalized = f.replace('\\', '/');
            if (path.isEmpty()) {
                int slash = normalized.indexOf('/');
                String entry = (slash >= 0) ? normalized.substring(0, slash) : normalized;
                if (!entryNames.contains(entry)) {
                    entryNames.add(entry);
                }
            } else if (normalized.startsWith(path + "/")) {
                String remainder = normalized.substring(path.length() + 1);
                int slash = remainder.indexOf('/');
                String entry = (slash >= 0) ? remainder.substring(0, slash) : remainder;
                if (!entryNames.contains(entry)) {
                    entryNames.add(entry);
                }
            }
        }

        // Convert to VirtualFile array
        VirtualFile[] result = new VirtualFile[entryNames.size()];
        for (int i = 0; i < entryNames.size(); i++) {
            result[i] = new GiteaVirtualFile(config, build,
                    childPath(entryNames.get(i)), allFiles);
        }
        return result;
    }

    // ---- internal helpers -----------------------------------------------

    /**
     * Checks whether a file physically exists at this path by making an
     * HTTP HEAD request. Throws IOException if the file doesn't exist.
     */
    private void existsAsFile() throws IOException {
        String token = resolveToken();
        if (token == null) {
            throw new IOException("No API token configured");
        }
        String packageName = resolvePackageName();
        String packageVersion = packageVersion();

        if (!GiteaClient.exists(
                config.getServerUrl(),
                config.getOwner(),
                packageName,
                packageVersion,
                path,
                token)) {
            throw new IOException("File does not exist: " + path);
        }
    }

    private String resolveToken() {
        if (config == null || config.getCredentialsId() == null) {
            return null;
        }
        StringCredentials credential = CredentialsMatchers.firstOrNull(
                CredentialsProvider.lookupCredentials(
                        StringCredentials.class,
                        Jenkins.get(),
                        hudson.security.ACL.SYSTEM,
                        Collections.emptyList()
                ),
                CredentialsMatchers.withId(config.getCredentialsId())
        );
        if (credential == null) {
            return null;
        }
        return credential.getSecret().getPlainText();
    }
}
