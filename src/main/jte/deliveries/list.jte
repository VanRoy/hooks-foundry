@import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.*
@param Nav nav
@param DeliveryList list
@param Notice notice = null
!{boolean deadLetters = list.statuses().stream().anyMatch(o -> o.selected() && o.value().equals("DEAD_LETTER"));}
@template.layout(title = deadLetters ? "Dead letters" : "Deliveries", section = deadLetters ? "dead-letters" : "deliveries", nav = nav, notice = notice,
crumbs = @`Webhooks / <b>@if(deadLetters)Dead letters@else Deliveries@endif</b>`,
content = @`
    <div class="page-head">
        <div>
            <h1>@if(deadLetters)Dead letters@else Deliveries@endif</h1>
            <p>@if(deadLetters)Deliveries that exhausted their retries. Fix the endpoint, then replay them.@else Every webhook sent, with its retries and final outcome.@endif</p>
        </div>
        <div class="actions">
            <label class="live btn"><input type="checkbox" id="live" aria-label="Refresh every 5 seconds">Live</label>
        </div>
    </div>

    <div class="card" style="padding:14px 16px">
        <div class="row" style="justify-content:space-between;margin-bottom:10px"><b>Volume · last 24h</b>
            <div class="row" style="font-size:12.5px">
                <span class="badge" data-status="success" title="Succeeded or discarded">${list.ok24h()}</span>
                <span class="badge" data-status="retrying" title="Pending or retrying">${list.retrying24h()}</span>
                <span class="badge" data-status="dead_letter" title="Failed or dead letter">${list.failed24h()}</span>
            </div>
        </div>
        <div class="chart" role="img" aria-label="Deliveries per hour over the last 24 hours">
            @for(Bar b : list.bars())
                <div class="col" title="${b.label()}"><i class="ok" style="height:${b.okHeight()}%"></i><i class="warn" style="height:${b.warnHeight()}%"></i><i class="err" style="height:${b.errHeight()}%"></i></div>
            @endfor
        </div>
        <div class="chart-axis"><span>24 h ago</span><span>12 h ago</span><span>now</span></div>
    </div>

    <div class="card">
        <header>
            <form class="filter-bar" style="flex:1" action="/ui/deliveries" method="get"
                  hx-get="/ui/deliveries" hx-target="#results" hx-select="#results" hx-swap="outerHTML" hx-push-url="true"
                  hx-trigger="change, input changed delay:350ms from:find input[type=search], submit">
                <input class="input" type="search" name="q" value="${list.text()}" placeholder="Event id, URL, error…" aria-label="Search">
                <select class="select" name="tenant" aria-label="Tenant">
                    @for(Option o : list.tenants())<option value="${o.value()}" selected="${o.selected()}">${o.label()}</option>@endfor
                </select>
                <select class="select" name="status" aria-label="Status">
                    @for(Option o : list.statuses())<option value="${o.value()}" selected="${o.selected()}">${o.label()}</option>@endfor
                </select>
                <input class="input mono" type="search" name="event_type" value="${list.eventType()}" placeholder="event.type" aria-label="Event type" style="width:150px">
                <select class="select" name="range" aria-label="Time range">
                    @for(Option o : list.ranges())<option value="${o.value()}" selected="${o.selected()}">${o.label()}</option>@endfor
                </select>
                @if(list.subscriptionId() != null)
                    <input type="hidden" name="subscription" value="${list.subscriptionId()}">
                    <a class="chip on" href="/ui/deliveries" title="Remove the subscription filter">Subscription: ${list.subscriptionName()} ✕</a>
                @endif
            </form>
        </header>
        <%-- Polled every 5 s while "Live" is on; filters replace it with the matching results --%>
        <section id="results" hx-get="${list.currentUrl()}" hx-select="#results" hx-swap="outerHTML"
                 hx-trigger="every 5s [document.getElementById('live')?.checked]">
            @template.components.deliveriesTable(rows = list.rows())
            @template.components.pager(pager = list.pager())
        </section>
    </div>
`)
