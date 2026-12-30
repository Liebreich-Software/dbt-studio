select
    o.order_id,
    o.customer_id,
    o.gross_amount_eur,
    o.discount_eur,
    o.net_amount_eur,
    o.ordered_at
from {{ ref('stg_orders') }} as o
