@import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.*
@param Nav nav
@param SubscriptionDetail subscription
@param Notice notice = null
@param RevealedKey revealed = null
!{var s = subscription;}
@template.layout(title = s.name(), section = "subscriptions", nav = nav, notice = notice,
crumbs = @`<a href="/ui/subscriptions">Subscriptions</a> / <b>${s.name()}</b>`,
dialogs = revealed == null ? null : @`@template.components.keyDialog(key = revealed)`,
content = @`
    <div class="page-head">
        <div>
            <div class="row"><h1>${s.name()}</h1>@template.components.badge(status = s.status(), label = s.statusLabel())</div>
            <p class="copy mono">${s.id()} @template.components.copy(value = s.id(), title = "Copy subscription id")</p>
        </div>
        <div class="actions">
            @if(s.status().equals("enabled"))
                <form method="post" action="/ui/subscriptions/${s.id()}/status" class="inline"><input type="hidden" name="status" value="PAUSED"><button class="btn" type="submit">Pause</button></form>
                <form method="post" action="/ui/subscriptions/${s.id()}/status" class="inline"><input type="hidden" name="status" value="DISABLED"><button class="btn" type="submit">Disable</button></form>
            @else
                <form method="post" action="/ui/subscriptions/${s.id()}/status" class="inline"><input type="hidden" name="status" value="ENABLED"><button class="btn primary" type="submit">Enable</button></form>
            @endif
            <a class="btn" href="/ui/subscriptions/${s.id()}/edit">Edit</a>
            <form method="post" action="/ui/subscriptions/${s.id()}/delete" class="inline"
                  hx-confirm="Delete ${s.name()}? Pending deliveries to this endpoint will be dropped. This cannot be undone.">
                <button class="btn danger" type="submit">Delete</button>
            </form>
        </div>
    </div>

    @if(!s.status().equals("enabled"))
        <div class="alert warn">@template.components.icon(name = "warn")<div><b>This subscription is ${s.statusLabel().toLowerCase()}.</b> <span class="muted">Events routed to it are recorded as discarded and are not sent.</span></div></div>
    @endif

    <div class="grid-main">
        <div class="stack">
            <div class="card">
                <header><h2>Configuration</h2></header>
                <div class="body">
                    <dl class="kv">
                        <dt>Endpoint</dt><dd class="mono copy" style="overflow-wrap:anywhere">${s.url()} @template.components.copy(value = s.url(), title = "Copy URL")</dd>
                        <dt>Tenant</dt><dd>${s.tenantId()}</dd>
                        <dt>Event types</dt><dd>@for(String type : s.eventTypes())<span class="tag">${type}</span> @else<span class="muted">none: this subscription receives nothing</span>@endfor</dd>
                        <dt>Signature</dt><dd><span class="tag">${s.signature()}</span></dd>
                        @if(s.endpointId() != null)<dt>Endpoint id</dt><dd class="mono copy">${s.endpointId()} @template.components.copy(value = s.endpointId(), title = "Copy endpoint id")</dd>@endif
                        <dt>Created</dt><dd>${s.created()}</dd>
                        <dt>Updated</dt><dd>${s.updated()}</dd>
                    </dl>
                </div>
            </div>

            <div class="card">
                <header><h2>Recent deliveries</h2><div class="actions"><a class="btn sm ghost" href="${s.deliveriesUrl()}">View all →</a></div></header>
                @template.components.deliveriesTable(rows = s.recentDeliveries(), showSubscription = false, emptyMessage = "Nothing delivered to this endpoint yet.")
            </div>
        </div>

        <div class="stack">
            <div class="card">
                <header><h2>Signing keys</h2>
                    <div class="actions">
                        <form method="post" action="/ui/subscriptions/${s.id()}/rotate-key" class="inline"
                              hx-confirm="Generate a new signing key? The current key keeps signing for 24 hours.">
                            <button class="btn sm" type="submit">Rotate key</button>
                        </form>
                    </div>
                </header>
                <div class="body">
                    <ol class="timeline">
                        @for(SigningKey k : s.keys())
                            <li style="--c:var(--${k.tone()})"><span class="dot"></span><div><b>${k.label()}</b><div class="muted" style="font-size:12.5px">${k.state()}</div></div><span class="tag">${k.maskedKey()}</span></li>
                        @endfor
                    </ol>
                    <p class="muted" style="font-size:12.5px;margin-top:10px">Secrets are only shown once, when created or rotated.</p>
                </div>
            </div>
        </div>
    </div>
`)
