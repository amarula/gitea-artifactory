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
import hudson.model.AbstractDescribableImpl;
import hudson.model.Descriptor;
import hudson.model.Item;
import hudson.model.Run;
import hudson.security.ACL;
import hudson.util.FormValidation;
import hudson.util.ListBoxModel;
import jenkins.model.ArtifactManagerFactory;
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

    @Override
    public GiteaArtifactManager managerFor(Run<?, ?> build) {
        return new GiteaArtifactManager(build, this);
    }

    @Extension
    @Symbol("gitea")
    public static class DescriptorImpl extends Descriptor<ArtifactManagerFactory> {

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
    }
}
