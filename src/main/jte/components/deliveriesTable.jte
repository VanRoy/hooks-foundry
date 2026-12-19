@import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.DeliveryRow
@import java.util.List
@param List<DeliveryRow> rows
@param boolean showSubscription = true
@param String emptyMessage = "No delivery matches these filters."
<div class="table-wrap">
    <table class="table">
        <thead><tr><th>Time</th><th>Event</th>@if(showSubscription)<th>Subscription</th>@endif<th class="hide-sm">Destination</th><th class="num">Attempts</th><th>HTTP</th><th>Status</th><th></th></tr></thead>
        <tbody>
        @for(DeliveryRow d : rows)
            <tr>
                <td><a class="mono" href="/ui/deliveries/${d.id()}">${d.time()}</a><span class="sub">${d.date()}</span></td>
                <td><span class="tag">${d.eventType()}</span><span class="sub mono">${d.shortEventId()}</span></td>
                @if(showSubscription)<td><a class="name" href="/ui/subscriptions/${d.subscriptionId()}">${d.subscriptionName()}</a><span class="sub">${d.tenantId()}</span></td>@endif
                <td class="mono muted ellipsis hide-sm" title="${d.destination()}">${d.destination()}</td>
                <td class="num">${d.attempts()}</td>
                <td><span class="http ${d.httpTone()}">${d.http()}</span></td>
                <td>@template.components.badge(status = d.status(), label = d.statusLabel())</td>
                <td class="num">
                    @if(d.replayable() && !d.status().equals("retrying") && !d.status().equals("pending"))
                        <form method="post" action="/ui/deliveries/${d.id()}/replay" class="inline"><button class="btn sm" type="submit">Replay</button></form>
                    @endif
                </td>
            </tr>
        @else
            <tr class="empty"><td colspan="8">${emptyMessage}</td></tr>
        @endfor
        </tbody>
    </table>
</div>
