// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
// "msal-redirect-bridge.min.js" belongs to the sign-in library, and the build copies it from there.
globalThis.msalRedirectBridge.broadcastResponseToMainFrame().catch((error) => {
  console.error(error);
  document.querySelector('p').textContent = 'You could not be signed in. Close this window and try again.';
});
