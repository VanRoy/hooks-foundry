@import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.*
@param Nav nav
@param DeliveryDetail delivery
@param Notice notice = null
!{var d = delivery; var r = delivery.row();}
@template.layout(title = r.eventType() + " delivery", section = "deliveries", nav = nav, notice = notice,
crumbs = @`<a href="/ui/deliveries">Deliveries</a> / <b class="mono">${r.shortEventId()}</b>`,
content = @`
    <div class="page-head">
        <div>
            <div class="row"><h1>${r.eventType()}</h1>@template.components.badge(status = r.status(), label = r.statusLabel())</div>
            <p>to @if(d.subscriptionExists())<a href="/ui/subscriptions/${r.subscriptionId()}">${r.subscriptionName()}</a> · ${r.tenantId()}@else<span class="muted">${r.subscriptionName()}</span>@endif · <span class="mono">${d.eventId()}</span></p>
        </div>
        <div class="actions">
            @if(r.replayable())
                <form method="post" action="/ui/deliveries/${r.id()}/replay" class="inline"
                      hx-confirm="${r.status().equals("retrying") || r.status().equals("pending") ? "This delivery is still being retried. Replay it now anyway?" : null}">
                    <button class="btn primary" type="submit">@template.components.icon(name = "replay")Replay delivery</button>
                </form>
            @endif
        </div>
    </div>

    @if(r.status().equals("dead_letter") || r.status().equals("failed"))
        <div class="alert">@template.components.icon(name = "alert")<div><b>@if(r.status().equals("dead_letter"))Gave up after ${r.attempts()} attempts.@else Failed permanently: the endpoint rejected the delivery.@endif</b>
            @if(d.error() != null)<div class="muted">Last error: <span class="mono" style="color:var(--text)">${d.error()}</span></div>@endif</div></div>
    @elseif(r.status().equals("retrying"))
        <div class="alert warn">@template.components.icon(name = "warn")<div><b>Retrying.</b> @if(d.error() != null)<span class="muted">Last error: <span class="mono" style="color:var(--text)">${d.error()}</span></span>@endif</div></div>
    @elseif(r.status().equals("discarded") && d.error() != null)
        <div class="alert warn">@template.components.icon(name = "warn")<div><b>Discarded.</b> <span class="muted">${d.error()}</span></div></div>
    @endif

    <div class="grid-main">
        <div class="stack">
            <div class="card">
                <header><h2>Payload</h2>@if(d.payload() != null)<span class="tag">${d.payloadSize()}</span><div class="actions"><button type="button" class="btn sm" data-copy="${d.payload()}">Copy</button></div>@endif</header>
                <div class="body">
                    @if(d.payload() != null)<pre class="code-block">${d.payload()}</pre>@else<p class="muted">No payload recorded for this delivery.</p>@endif
                </div>
            </div>
            <div class="card">
                <header><h2>Request headers</h2></header>
                <div class="body">
                    <dl class="kv mono" style="grid-template-columns:170px 1fr">
                        <dt>webhook-id</dt><dd>${d.eventId()}</dd>
                        <dt>webhook-signature</dt><dd style="overflow-wrap:anywhere">@if(d.signature() != null)${d.signature()}@else<span class="muted">not signed (never sent)</span>@endif</dd>
                        <dt>content-type</dt><dd>application/json</dd>
                    </dl>
                </div>
            </div>
        </div>
        <div class="stack">
            <div class="card">
                <header><h2>Summary</h2></header>
                <div class="body"><dl class="kv" style="grid-template-columns:110px 1fr">
                    <dt>Attempts</dt><dd><b>${r.attempts()}</b></dd>
                    <dt>Last HTTP</dt><dd><span class="http ${r.httpTone()}">${r.http()}</span></dd>
                    <dt>First seen</dt><dd>${d.firstSeen()}</dd>
                    <dt>Last attempt</dt><dd>${d.lastAttempt()}</dd>
                    <dt>Destination</dt><dd class="mono" style="font-size:12px;overflow-wrap:anywhere">${r.destination()}</dd>
                    <dt>Delivery id</dt><dd class="mono copy" style="font-size:12px">${r.id()}</dd>
                </dl></div>
            </div>
        </div>
    </div>
`)
