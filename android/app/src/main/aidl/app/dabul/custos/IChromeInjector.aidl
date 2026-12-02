package app.dabul.custos;

import app.dabul.custos.IInjectorCallback;

// Runs inside Shizuku's process (system "shell" user), the only kind of process Chrome lets use its DevTools channel.
interface IChromeInjector {
    void start(String payload, IInjectorCallback cb) = 1;
    void stop() = 2;
    String status() = 3;
    void destroy() = 16777114; // Shizuku's reserved "destroy" transaction
}
