#pragma once

// Included after WebView2 and the player event dispatch declaration.
class PlayerWebViewFailureHandler final : public ICoreWebView2ProcessFailedEventHandler {
    ULONG references = 1;

public:
    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID iid, void** object) override {
        if (!object) return E_POINTER;
        *object = nullptr;
        if (iid != IID_IUnknown && iid != IID_ICoreWebView2ProcessFailedEventHandler) return E_NOINTERFACE;
        *object = static_cast<ICoreWebView2ProcessFailedEventHandler*>(this);
        AddRef();
        return S_OK;
    }

    ULONG STDMETHODCALLTYPE AddRef() override { return ++references; }
    ULONG STDMETHODCALLTYPE Release() override {
        const auto remaining = --references;
        if (!remaining) delete this;
        return remaining;
    }

    HRESULT STDMETHODCALLTYPE Invoke(ICoreWebView2*, ICoreWebView2ProcessFailedEventArgs* args) override {
        COREWEBVIEW2_PROCESS_FAILED_KIND kind;
        if (SUCCEEDED(args->get_ProcessFailedKind(&kind)) &&
            (kind == COREWEBVIEW2_PROCESS_FAILED_KIND_BROWSER_PROCESS_EXITED ||
             kind == COREWEBVIEW2_PROCESS_FAILED_KIND_RENDER_PROCESS_EXITED)) {
            dispatchPlayerEvent(L"{\"type\":\"player_renderer_exited\"}");
        }
        return S_OK;
    }
};

inline void watchPlayerWebViewFailure(ICoreWebView2* webview) {
    EventRegistrationToken token{};
    auto* handler = new PlayerWebViewFailureHandler();
    webview->add_ProcessFailed(handler, &token);
    handler->Release();
}
