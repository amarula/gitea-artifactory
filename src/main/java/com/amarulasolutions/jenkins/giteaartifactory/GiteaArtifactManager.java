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

import com.cloudbees.plugins.credentials.CredentialsMatchers;
import com.cloudbees.plugins.credentials.CredentialsProvider;
import hudson.FilePath;
import hudson.Launcher;
import hudson.model.BuildListener;
import hudson.model.Run;
import jenkins.model.ArtifactManager;
import jenkins.model.Jenkins;
import jenkins.util.VirtualFile;
import org.jenkinsci.plugins.plaincredentials.StringCredentials;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Core artifact lifecycle manager bound to a specific Jenkins {@link Run}.
 * <p>
 * Intercepts {@code archiveArtifacts}, build deletion, and artifact
 * browsing by delegating to the Gitea Generic Package Registry API.
 */
public class GiteaArtifactManager extends ArtifactManager {

    private static final Logger LOGGER = Logger.getLogger(GiteaArtifactManager.class.getName());

    private final GiteaArtifactManagerFactory config;
    private final Set<String> archivedFiles = new LinkedHashSet<>();
    private transient Run<?, ?> build;

    /**
     * @param build  the Jenkins build this manager is bound to
     * @param config the global factory configuration
     */
    public GiteaArtifactManager(Run<?, ?> build, GiteaArtifactManagerFactory config) {
        this.build = build;
        this.config = config;
    }

    /**
     * Called when the build is loaded from disk.
     * Restores the transient build reference.
     */
    @Override
    public void onLoad(Run<?, ?> build) {
        this.build = build;
        GiteaClient.configure(config.getTrustSelfSigned());
    }

    /**
     * Resolves the Gitea API token from the configured Jenkins credential.
     *
     * @return the plain-text token, or {@code null} if not found
     */
    private String resolveToken() {
        if (config == null || config.getCredentialsId() == null) {
            LOGGER.warning("No credentialsId configured for Gitea Artifact Manager");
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
            LOGGER.warning("Could not find credentials with id: " + config.getCredentialsId());
            return null;
        }
        return credential.getSecret().getPlainText();
    }

    /**
     * Resolves the sanitized Gitea package name from the Jenkins job name.
     */
    private String resolvePackageName() {
        return GiteaClient.sanitizePackageName(build.getParent().getName());
    }

    /**
     * Archives artifacts by uploading each matched file to the Gitea
     * Generic Package Registry via HTTP PUT.
     */
    @Override
    public void archive(FilePath workspace, Launcher launcher,
                        BuildListener listener, Map<String, String> artifacts)
            throws IOException, InterruptedException {

        String token = resolveToken();
        if (token == null) {
            listener.error("Gitea Artifact Manager: No valid API token found. "
                    + "Please configure credentials.");
            return;
        }

        String packageName = resolvePackageName();
        String packageVersion = Integer.toString(build.getNumber());

        listener.getLogger().println(
                "Gitea Artifact Manager: Archiving artifacts for "
                        + packageName + " #" + packageVersion);

        int uploaded = 0;
        for (Map.Entry<String, String> entry : artifacts.entrySet()) {
            String pattern = entry.getKey();

            // Resolve files matching the pattern in the workspace
            FilePath[] files = workspace.list(pattern);
            if (files.length == 0) {
                listener.getLogger().println(
                        "  No files matched pattern: " + pattern);
                continue;
            }

            for (FilePath file : files) {
                // Compute the relative path for the Gitea package filename
                String relativePath = computeRelativePath(workspace, file);

                listener.getLogger().println(
                        "  Uploading: " + relativePath + " ...");

                try (InputStream in = file.read()) {
                    GiteaClient.upload(
                            config.getServerUrl(),
                            config.getOwner(),
                            packageName,
                            packageVersion,
                            relativePath,
                            token,
                            in,
                            file.length()
                    );
                    uploaded++;
                    archivedFiles.add(relativePath);
                    listener.getLogger().println("  OK: " + relativePath);
                } catch (IOException e) {
                    listener.error("  FAILED: " + relativePath + " - " + e.getMessage());
                    LOGGER.log(Level.SEVERE, "Failed to upload artifact: " + relativePath, e);
                }
            }
        }

        listener.getLogger().println(
                "Gitea Artifact Manager: Uploaded " + uploaded + " artifact(s).");
    }

    /**
     * Deletes the entire package version from Gitea when the build is deleted.
     */
    @Override
    public boolean delete() throws IOException, InterruptedException {
        String token = resolveToken();
        if (token == null) {
            LOGGER.warning("Cannot delete artifacts: no API token configured");
            return false;
        }

        String packageName = resolvePackageName();
        String packageVersion = Integer.toString(build.getNumber());

        LOGGER.info("Deleting Gitea package: " + config.getOwner()
                + "/" + packageName + "/" + packageVersion);

        return GiteaClient.deletePackageVersion(
                config.getServerUrl(),
                config.getOwner(),
                packageName,
                packageVersion,
                token
        );
    }

    /**
     * Returns the root virtual file for browsing artifacts.
     */
    @Override
    public VirtualFile root() {
        return new GiteaVirtualFile(config, build, "", archivedFiles);
    }

    /**
     * Computes a workspace-relative path for the given file.
     */
    private static String computeRelativePath(FilePath workspace, FilePath file) {
        String wsPath = workspace.getRemote();
        String filePath = file.getRemote();
        if (filePath.startsWith(wsPath)) {
            String rel = filePath.substring(wsPath.length());
            if (rel.startsWith("/") || rel.startsWith("\\")) {
                rel = rel.substring(1);
            }
            return rel.replace('\\', '/');
        }
        return file.getName();
    }
}
