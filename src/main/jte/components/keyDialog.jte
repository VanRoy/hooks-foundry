@import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.RevealedKey
@param RevealedKey key
<%-- hx-history=false: htmx must not keep this page (and the secret) in its localStorage history cache --%>
<dialog data-open hx-history="false" aria-labelledby="key-dialog-title">
    <header>
        <span class="icon-wrap">@template.components.icon(name = "key")</span>
        <div><h2 id="key-dialog-title" style="font-size:16px">${key.title()}</h2><div class="muted" style="font-size:12.5px">${key.subtitle()}</div></div>
    </header>
    <div class="body">
        @if(key.kind().equals("secret"))
            <p>Share this signing secret with the endpoint owner. <b>It will not be shown again.</b></p>
        @else
            <p>Share this public key with the endpoint owner to verify <code>v2a</code> signatures. The private key never leaves Hooks Foundry.</p>
        @endif
        <div class="secret"><code>${key.key()}</code><button type="button" class="btn sm" data-copy="${key.key()}">Copy</button></div>
        @if(key.endpointId() != null)
            <div class="secret"><span class="muted">Endpoint id</span><code>${key.endpointId()}</code><button type="button" class="btn sm" data-copy="${key.endpointId()}">Copy</button></div>
        @endif
        @if(key.title().startsWith("New"))
            <div class="alert warn">@template.components.icon(name = "warn")<span style="color:var(--text)">The previous key keeps signing for 24 hours, so the consumer can roll over.</span></div>
        @endif
    </div>
    <footer><button type="button" class="btn primary" data-close>@if(key.kind().equals("secret"))I've saved the secret@else Done@endif</button></footer>
</dialog>
