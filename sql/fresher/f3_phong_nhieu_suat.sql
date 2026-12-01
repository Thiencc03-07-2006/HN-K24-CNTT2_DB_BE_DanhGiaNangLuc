-- F3. Phòng có nhiều suất chiếu (xem đề). Viết MỘT câu SELECT bên dưới, kết thúc bằng dấu ;
select r.name as room_name, count(s.id) as so_suat, sum(s.available_seats) as tong_ghe_trong
from showtimes s
         join rooms r ON r.id = s.room_id
where b.status = 'CONFIRMED'
group by r.id, r.name
having count(s.id) >= 3
order by so_suat desc, room_name asc;