declare global {
  interface Window {
    chatApiUrl: string;
    chatOidc?: { issuer: string; origin: string };
  }
}

export const environment = {
  production: false,
  apiUrl: window.chatApiUrl,
  oidc: window.chatOidc
};
