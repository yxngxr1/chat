// Karma does not load index.html, where SockJS gets its browser global.
window.global = window;
