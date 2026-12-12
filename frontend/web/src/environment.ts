declare global {
  interface Window {
    chatApiUrl: string;
  }
}

export const environment = {
  production: false,
  apiUrl: window.chatApiUrl
};
