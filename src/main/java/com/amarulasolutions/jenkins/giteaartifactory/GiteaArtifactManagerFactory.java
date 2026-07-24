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
import com.cloudbees.plugins.credentials.common.StandardListBoxModel;
import hudson.Extension;
import hudson.model.Run;
import hudson.security.ACL;
import hudson.util.FormValidation;
import hudson.util.ListBoxModel;
import jenkins.model.ArtifactManagerFactory;
import jenkins.model.ArtifactManagerFactoryDescriptor;
import jenkins.model.Jenkins;
import org.jenkinsci.Symbol;
import org.jenkinsci.plugins.plaincredentials.StringCredentials;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.DataBoundSetter;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.verb.POST;

import javax.servlet.ServletException;
import java.io.IOException;
import java.util.Collections;

/**
 * Global configuration and factory for the Gitea Artifact Manager.
 * <p>
 * Exposes fields for the Jenkins global configuration UI (serverUrl, owner,
 * credentialsId) and instantiates a new {@link GiteaArtifactManager} for
 * every build execution.
 */
@Extension
@Symbol("gitea")
public class GiteaArtifactManagerFactory extends ArtifactManagerFactory {

    private String serverUrl;
    private String owner;
    private String credentialsId;
    private boolean trustSelfSigned;

    @DataBoundConstructor
    public GiteaArtifactManagerFactory() {
    }

    public String getServerUrl() {
        return serverUrl;
    }

    @DataBoundSetter
    public void setServerUrl(String serverUrl) {
        this.serverUrl = serverUrl;
    }

    public String getOwner() {
        return owner;
    }

    @DataBoundSetter
    public void setOwner(String owner) {
        this.owner = owner;
    }

    public String getCredentialsId() {
        return credentialsId;
    }

    @DataBoundSetter
    public void setCredentialsId(String credentialsId) {
        this.credentialsId = credentialsId;
    }

    public boolean getTrustSelfSigned() {
        return trustSelfSigned;
    }

    @DataBoundSetter
    public void setTrustSelfSigned(boolean trustSelfSigned) {
        this.trustSelfSigned = trustSelfSigned;
    }

    @Override
    public GiteaArtifactManager managerFor(Run<?, ?> build) {
        GiteaClient.configure(trustSelfSigned);
        return new GiteaArtifactManager(build, this);
    }

    @Extension
    @Symbol("gitea")
    public static class DescriptorImpl extends ArtifactManagerFactoryDescriptor {

        @Override
        public String getDisplayName() {
            return Messages.GiteaArtifactManagerFactory_DisplayName();
        }

        /**
         * Populates the credentials dropdown with StringCredentials (API tokens).
         */
        @POST
        public ListBoxModel doFillCredentialsIdItems(
                @QueryParameter String credentialsId) {
            if (!Jenkins.get().hasPermission(Jenkins.ADMINISTER)) {
                return new StandardListBoxModel();
            }
            return new StandardListBoxModel()
                    .includeEmptyValue()
                    .includeAs(ACL.SYSTEM, Jenkins.get(), StringCredentials.class);
        }

        /**
         * Validates the server URL field.
         */
        @POST
        public FormValidation doCheckServerUrl(@QueryParameter String value)
                throws IOException, ServletException {
            if (value == null || value.trim().isEmpty()) {
                return FormValidation.error(Messages.GiteaArtifactManagerFactory_ServerUrlRequired());
            }
            if (!value.startsWith("http://") && !value.startsWith("https://")) {
                return FormValidation.error(Messages.GiteaArtifactManagerFactory_ServerUrlInvalid());
            }
            return FormValidation.ok();
        }

        /**
         * Validates the owner field.
         */
        @POST
        public FormValidation doCheckOwner(@QueryParameter String value)
                throws IOException, ServletException {
            if (value == null || value.trim().isEmpty()) {
                return FormValidation.error(Messages.GiteaArtifactManagerFactory_OwnerRequired());
            }
            return FormValidation.ok();
        }

        /**
         * Tests connectivity to the Gitea instance using the configured
         * server URL, owner, and API token credentials.
         */
        @POST
        public FormValidation doTestConnection(
                @QueryParameter String serverUrl,
                @QueryParameter String owner,
                @QueryParameter String credentialsId,
                @QueryParameter boolean trustSelfSigned) {
            if (serverUrl == null || serverUrl.trim().isEmpty()) {
                return FormValidation.error(Messages.GiteaArtifactManagerFactory_ServerUrlRequired());
            }
            if (owner == null || owner.trim().isEmpty()) {
                return FormValidation.error(Messages.GiteaArtifactManagerFactory_OwnerRequired());
            }
            if (credentialsId == null || credentialsId.trim().isEmpty()) {
                return FormValidation.error(
                        "API token credential is required to test the connection.");
            }

            // Resolve the token
            StringCredentials credential = CredentialsMatchers.firstOrNull(
                    CredentialsProvider.lookupCredentials(
                            StringCredentials.class,
                            Jenkins.get(),
                            ACL.SYSTEM,
                            Collections.emptyList()
                    ),
                    CredentialsMatchers.withId(credentialsId)
            );

            if (credential == null) {
                return FormValidation.error(
                        "Could not find credentials with ID '" + credentialsId + "'.");
            }

            String token = credential.getSecret().getPlainText();

            // Apply trust-self-signed setting before making the API call
            GiteaClient.configure(trustSelfSigned);

            try {
                String message = GiteaClient.testConnection(
                        serverUrl.trim(), owner.trim(), token);
                return FormValidation.ok(message);
            } catch (IOException e) {
                return FormValidation.error(e, "Connection failed: " + e.getMessage());
            }
        }
    }
}
