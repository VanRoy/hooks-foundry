@import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.*
@param Nav nav
@param SubscriptionList list
@param Notice notice = null
@template.layout(title = "Subscriptions", section = "subscriptions", nav = nav, notice = notice,
crumbs = @`Webhooks / <b>Subscriptions</b>`,
content = @`
    <div class="page-head">
        <div><h1>Subscriptions</h1><p>Endpoints that receive events, across all tenants.</p></div>
        <div class="actions"><a class="btn primary" href="/ui/subscriptions/new">@template.components.icon(name = "plus")New subscription</a></div>
    </div>

    <div class="kpis">
        @for(Kpi kpi : list.kpis())
            <div class="kpi" data-tone="${kpi.tone()}">
                <div class="label">${kpi.label()}</div>
                <div class="value">${kpi.value()}@if(kpi.hint() != null && kpi.label().startsWith("Paused"))<small>${kpi.hint()}</small>@endif</div>
                @if(kpi.hint() != null && !kpi.label().startsWith("Paused"))<div class="hint">${kpi.hint()}</div>@endif
            </div>
        @endfor
    </div>

    <div class="card">
        <header>
            <form class="filter-bar" style="flex:1" action="/ui/subscriptions" method="get"
                  hx-get="/ui/subscriptions" hx-target="#results" hx-select="#results" hx-swap="outerHTML" hx-push-url="true"
                  hx-trigger="change, input changed delay:350ms from:find input[type=search], submit">
                <input class="input" type="search" name="q" value="${list.text()}" placeholder="Filter by name or URL…" aria-label="Filter by name or URL">
                <select class="select" name="tenant" aria-label="Tenant">
                    @for(Option o : list.tenants())<option value="${o.value()}" selected="${o.selected()}">${o.label()}</option>@endfor
                </select>
                <select class="select" name="status" aria-label="Status">
                    @for(Option o : list.statuses())<option value="${o.value()}" selected="${o.selected()}">${o.label()}</option>@endfor
                </select>
                <span class="grow"></span>
                @if(list.filtered())<a class="reset" href="/ui/subscriptions">Clear filters</a>@endif
            </form>
        </header>
        <section id="results">
            <div class="table-wrap">
                <table class="table">
                    <thead><tr><th>Name</th><th>Tenant</th><th>Endpoint</th><th class="hide-sm">Events</th><th>Signature</th><th>Status</th><th>Created</th></tr></thead>
                    <tbody>
                    @for(SubscriptionRow s : list.rows())
                        <tr>
                            <td><a class="name" href="/ui/subscriptions/${s.id()}">${s.name()}</a><span class="sub mono">${s.shortId()}</span></td>
                            <td>${s.tenantId()}</td>
                            <td class="mono ellipsis" title="${s.url()}">${s.url()}</td>
                            <td class="hide-sm">
                                @if(s.eventTypes().isEmpty())<span class="muted">none</span>
                                @else<span class="tag">${s.eventTypes().get(0)}</span>@if(s.eventTypes().size() > 1) <span class="tag" title="${String.join(", ", s.eventTypes())}">+${s.eventTypes().size() - 1}</span>@endif
                                @endif
                            </td>
                            <td><span class="tag">${s.signature()}</span></td>
                            <td>@template.components.badge(status = s.status(), label = s.statusLabel())</td>
                            <td class="muted">${s.created()}</td>
                        </tr>
                    @else
                        <tr class="empty"><td colspan="7">
                            @if(list.filtered())No subscription matches these filters.
                            @else<div class="empty-state"><h2>No subscriptions yet</h2>Register an endpoint to start delivering webhooks.<br><a class="btn primary" href="/ui/subscriptions/new">New subscription</a></div>
                            @endif
                        </td></tr>
                    @endfor
                    </tbody>
                </table>
            </div>
            @template.components.pager(pager = list.pager())
        </section>
    </div>
`)
