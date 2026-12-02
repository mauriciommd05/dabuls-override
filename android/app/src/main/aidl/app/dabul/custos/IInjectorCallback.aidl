package app.dabul.custos;

// Messages from pages in Chrome (chrome.runtime.sendMessage) back to the app's engine.
interface IInjectorCallback {
    String onMessage(String json);
}
