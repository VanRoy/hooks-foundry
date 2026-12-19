@import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.*
@param Nav nav
@param SubscriptionFormView form
@template.layout(title = form.editing() ? "Edit " + form.name() : "New subscription", section = "subscriptions", nav = nav,
crumbs = @`<a href="/ui/subscriptions">Subscriptions</a> / <b>@if(form.editing())${form.name()}@else New@endif</b>`,
content = @`
    <div class="page-head">
        <div>
            <h1>@if(form.editing())Edit subscription@else New subscription@endif</h1>
            <p>@if(form.editing())Signing keys and status are managed from the subscription page.@else Register an endpoint to receive signed webhooks (Standard Webhooks).@endif</p>
        </div>
    </div>
    <div class="grid-main">
        <div class="card"><div class="body">
            <form class="form" method="post" action="${form.editing() ? "/ui/subscriptions/" + form.id() : "/ui/subscriptions"}" novalidate>
                @if(form.editing())
                    <input type="hidden" name="tenantId" value="${form.tenantId()}">
                    <label>Tenant<span class="readonly">${form.tenantId()}</span></label>
                @else
                    <label>Tenant
                        <input class="input" name="tenantId" value="${form.tenantId()}" required autocomplete="off">
                        @if(form.error("tenantId") != null)<span class="error">Tenant ${form.error("tenantId")}</span>@endif
                    </label>
                @endif
                <label>Name
                    <input class="input" name="name" value="${form.name()}" required autocomplete="off">
                    <span class="hint">Shown in the console only.</span>
                    @if(form.error("name") != null)<span class="error">Name ${form.error("name")}</span>@endif
                </label>
                <label>Endpoint URL
                    <input class="input mono" name="url" type="url" value="${form.url()}" placeholder="https://example.com/webhooks" required autocomplete="off">
                    @if(form.error("url") != null)<span class="error">URL ${form.error("url")}</span>@endif
                </label>
                <label>Event types
                    <textarea class="input mono" name="eventTypes" rows="2" placeholder="order.created, order.paid">${form.eventTypes()}</textarea>
                    <span class="hint">Comma or space separated. Leave empty to receive nothing until configured.</span>
                </label>
                @if(!form.editing())
                    <div class="stack" style="gap:6px">
                        <span style="font-weight:500">Signature</span>
                        <div><div class="segmented" role="radiogroup">
                            <label><input type="radio" name="signatureType" value="symmetric" checked="${form.signatureType().equals("symmetric")}"><span>Symmetric · HMAC (v1)</span></label>
                            <label><input type="radio" name="signatureType" value="asymmetric" checked="${form.signatureType().equals("asymmetric")}"><span>Asymmetric · Ed25519 (v2a)</span></label>
                        </div></div>
                        @if(form.error("signatureType") != null)<span class="error">${form.error("signatureType")}</span>@endif
                    </div>
                    <label class="symmetric-only">Secret <span class="hint">Optional: a <code>whsec_</code> secret to reuse. Generated when empty.</span>
                        <input class="input mono" name="secret" value="${form.secret()}" placeholder="whsec_…" autocomplete="off">
                        @if(form.error("secret") != null)<span class="error">Secret ${form.error("secret")}</span>@endif
                    </label>
                @else
                    <input type="hidden" name="signatureType" value="symmetric">
                @endif
                <div class="row" style="justify-content:flex-end;padding-top:6px">
                    <a class="btn ghost" href="${form.editing() ? "/ui/subscriptions/" + form.id() : "/ui/subscriptions"}">Cancel</a>
                    <button type="submit" class="btn primary">@if(form.editing())Save changes@else Create subscription@endif</button>
                </div>
            </form>
        </div></div>
        <div class="card">
            <header><h2>Verifying signatures</h2></header>
            <div class="body stack" style="gap:12px">
                <p class="muted">Each request carries <code>webhook-id</code>, <code>webhook-timestamp</code> and <code>webhook-signature</code> headers.</p>
<pre class="code-block"><span class="k">const</span> wh = <span class="k">new</span> Webhook(<span class="s">"whsec_…"</span>);
wh.verify(payload, headers);</pre>
                <p class="muted">Asymmetric subscriptions sign with Ed25519 (<code>v2a</code>): consumers only get the public key.</p>
                <a href="https://www.standardwebhooks.com/" hx-boost="false" target="_blank" rel="noopener">Standard Webhooks spec →</a>
            </div>
        </div>
    </div>
`)
